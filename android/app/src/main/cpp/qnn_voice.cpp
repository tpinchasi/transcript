// See qnn_voice.h. Only the public QNN API is used: the headers come from
// Qualcomm's SDK through the NPU kit, the libraries with the app (on phones
// with a Snapdragon NPU it can use).

#include "qnn_voice.h"

#include <android/log.h>
#include <dlfcn.h>

#include <algorithm>
#include <cstring>
#include <mutex>
#include <vector>

#include "HTP/QnnHtpDevice.h"
#include "HTP/QnnHtpPerfInfrastructure.h"
#include "QnnInterface.h"
#include "System/QnnSystemInterface.h"

#define LOG_TAG "qnnvoice"

namespace qnn_voice {

namespace {

constexpr int kFeatures = 80;

typedef Qnn_ErrorHandle_t (*GetProviders)(const QnnInterface_t ***, uint32_t *);
typedef Qnn_ErrorHandle_t (*GetSystemProviders)(const QnnSystemInterface_t ***, uint32_t *);

// The parts every graph-info version starts with.
struct Graph {
    const char *name = nullptr;
    Qnn_Tensor_t *inputs = nullptr, *outputs = nullptr;
    uint32_t numInputs = 0, numOutputs = 0;
};

bool graphOf(const QnnSystemContext_BinaryInfo_t *info, Graph *g) {
    uint32_t n = 0;
    const QnnSystemContext_GraphInfo_t *graphs = nullptr;
    switch (info->version) {
        case QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_1:
            n = info->contextBinaryInfoV1.numGraphs, graphs = info->contextBinaryInfoV1.graphs; break;
        case QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_2:
            n = info->contextBinaryInfoV2.numGraphs, graphs = info->contextBinaryInfoV2.graphs; break;
        case QNN_SYSTEM_CONTEXT_BINARY_INFO_VERSION_3:
            n = info->contextBinaryInfoV3.numGraphs, graphs = info->contextBinaryInfoV3.graphs; break;
        default: return false;
    }
    if (n != 1 || !graphs) return false;
    switch (graphs[0].version) {
#define TAKE(v) g->name = graphs[0].v.graphName; g->inputs = graphs[0].v.graphInputs; g->numInputs = graphs[0].v.numGraphInputs; \
                g->outputs = graphs[0].v.graphOutputs; g->numOutputs = graphs[0].v.numGraphOutputs; break;
        case QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_1: TAKE(graphInfoV1)
        case QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_2: TAKE(graphInfoV2)
        case QNN_SYSTEM_CONTEXT_GRAPH_INFO_VERSION_3: TAKE(graphInfoV3)
#undef TAKE
        default: return false;
    }
    return g->name && g->numInputs == 1 && g->numOutputs == 1;
}

// Tensor versions 1 and 2 start alike: what's used here is in both.
Qnn_TensorV1_t &v1(Qnn_Tensor_t &t) { return t.v1; }

}  // namespace

struct Npu {
    void *htp = nullptr, *system = nullptr;
    QNN_INTERFACE_VER_TYPE qnn{};
    QNN_SYSTEM_INTERFACE_VER_TYPE sys{};
    Qnn_BackendHandle_t backend = nullptr;
    Qnn_DeviceHandle_t device = nullptr;
    Qnn_ContextHandle_t context = nullptr;
    Qnn_GraphHandle_t graph = nullptr;
    QnnSystemContext_Handle_t sysContext = nullptr;
    QnnHtpDevice_PerfInfrastructure_t perf{};
    uint32_t powerId = 0;
    bool powered = false;
    std::vector<uint8_t> model;  // kept while the context is: QNN may point into it
    Qnn_Tensor_t input{}, output{};
    int frames = 0, dim = 0;
    std::vector<float> in, out;
    std::mutex lock;
};

static bool fail(std::string *why, const std::string &what) {
    if (why) *why = what;
    __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "%s", what.c_str());
    return false;
}

// As fast as the NPU goes while the voiceprints are made (a few seconds a
// call); the vote ends with close().
static void burst(Npu *n) {
    QnnDevice_Infrastructure_t infra = nullptr;
    if (!n->qnn.deviceGetInfrastructure || n->qnn.deviceGetInfrastructure(&infra) != QNN_SUCCESS || !infra) return;
    auto *htp = reinterpret_cast<QnnHtpDevice_Infrastructure_t *>(infra);
    if (htp->infraType != QNN_HTP_DEVICE_INFRASTRUCTURE_TYPE_PERF) return;
    n->perf = htp->perfInfra;
    if (!n->perf.createPowerConfigId || n->perf.createPowerConfigId(0, 0, &n->powerId) != QNN_SUCCESS) return;
    n->powered = true;
    QnnHtpPerfInfrastructure_PowerConfig_t dcvs = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIG_INIT;
    dcvs.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_DCVS_V3;
    auto &d = dcvs.dcvsV3Config;
    d.contextId = n->powerId;
    d.setDcvsEnable = 1;
    d.dcvsEnable = 0;
    d.powerMode = QNN_HTP_PERF_INFRASTRUCTURE_POWERMODE_PERFORMANCE_MODE;
    d.setSleepLatency = 1;
    d.sleepLatency = 40;
    d.setSleepDisable = 1;
    d.sleepDisable = 1;
    d.setBusParams = 1;
    d.busVoltageCornerMin = d.busVoltageCornerTarget = d.busVoltageCornerMax = DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    d.setCoreParams = 1;
    d.coreVoltageCornerMin = d.coreVoltageCornerTarget = d.coreVoltageCornerMax = DCVS_VOLTAGE_VCORNER_MAX_VOLTAGE_CORNER;
    QnnHtpPerfInfrastructure_PowerConfig_t latency = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIG_INIT;
    latency.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_RPC_CONTROL_LATENCY;
    latency.rpcControlLatencyConfig = 100;
    QnnHtpPerfInfrastructure_PowerConfig_t polling = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIG_INIT;
    polling.option = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIGOPTION_RPC_POLLING_TIME;
    polling.rpcPollingTimeConfig = QNN_HTP_PERF_INFRASTRUCTURE_POWER_CONFIG_MAX_RPC_POLLING_TIME;
    const QnnHtpPerfInfrastructure_PowerConfig_t *configs[] = {&dcvs, &latency, &polling, nullptr};
    if (n->perf.setPowerConfig(n->powerId, configs) != QNN_SUCCESS)
        __android_log_print(ANDROID_LOG_WARN, LOG_TAG, "couldn't raise the NPU's clocks");
}

Npu *open(const std::string &lib_dir, const void *model, size_t size, std::string *why) {
    auto *n = new Npu();
    auto bad = [&](const std::string &what) { fail(why, what); close(n); return nullptr; };
    n->htp = dlopen((lib_dir + "/libQnnHtp.so").c_str(), RTLD_NOW | RTLD_LOCAL);
    n->system = dlopen((lib_dir + "/libQnnSystem.so").c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!n->htp || !n->system) return bad(std::string("no QNN libraries: ") + dlerror());

    auto providers = reinterpret_cast<GetProviders>(dlsym(n->htp, "QnnInterface_getProviders"));
    const QnnInterface_t **list = nullptr;
    uint32_t count = 0;
    if (!providers || providers(&list, &count) != QNN_SUCCESS) return bad("no QNN interface");
    bool found = false;
    for (uint32_t i = 0; i < count && !found; ++i) {
        const auto &v = list[i]->apiVersion.coreApiVersion;
        if (v.major == QNN_API_VERSION_MAJOR && v.minor >= QNN_API_VERSION_MINOR) n->qnn = list[i]->QNN_INTERFACE_VER_NAME, found = true;
    }
    auto systemProviders = reinterpret_cast<GetSystemProviders>(dlsym(n->system, "QnnSystemInterface_getProviders"));
    const QnnSystemInterface_t **slist = nullptr;
    uint32_t scount = 0;
    if (!found || !systemProviders || systemProviders(&slist, &scount) != QNN_SUCCESS) return bad("no QNN interface of this version");
    found = false;
    for (uint32_t i = 0; i < scount && !found; ++i) {
        const auto &v = slist[i]->systemApiVersion;
        if (v.major == QNN_SYSTEM_API_VERSION_MAJOR && v.minor >= QNN_SYSTEM_API_VERSION_MINOR)
            n->sys = slist[i]->QNN_SYSTEM_INTERFACE_VER_NAME, found = true;
    }
    if (!found) return bad("no QNN system interface of this version");

    n->model.assign(static_cast<const uint8_t *>(model), static_cast<const uint8_t *>(model) + size);
    const QnnSystemContext_BinaryInfo_t *info = nullptr;
    Qnn_ContextBinarySize_t infoSize = 0;
    Graph g;
    if (n->sys.systemContextCreate(&n->sysContext) != QNN_SUCCESS ||
        n->sys.systemContextGetBinaryInfo(n->sysContext, n->model.data(), n->model.size(), &info, &infoSize) != QNN_SUCCESS ||
        !info || !graphOf(info, &g))
        return bad("not a prepared voiceprint model");
    n->input = g.inputs[0];
    n->output = g.outputs[0];
    const auto &i = v1(n->input), &o = v1(n->output);
    if (i.dataType != QNN_DATATYPE_FLOAT_32 || o.dataType != QNN_DATATYPE_FLOAT_32 || i.rank != 3 || o.rank != 2 ||
        i.dimensions[0] != 1 || i.dimensions[2] != kFeatures || o.dimensions[0] != 1)
        return bad("the prepared model's shapes aren't a voiceprint's");
    n->frames = int(i.dimensions[1]);
    n->dim = int(o.dimensions[1]);

    if (n->qnn.backendCreate(nullptr, nullptr, &n->backend) != QNN_SUCCESS) return bad("no QNN backend");
    if (n->qnn.deviceCreate && n->qnn.deviceCreate(nullptr, nullptr, &n->device) != QNN_SUCCESS) return bad("no NPU device");
    // Fails for a model prepared for a newer NPU generation than the phone's.
    if (n->qnn.contextCreateFromBinary(n->backend, n->device, nullptr, n->model.data(), n->model.size(), &n->context, nullptr) != QNN_SUCCESS)
        return bad("the prepared model isn't for this NPU");
    if (n->qnn.graphRetrieve(n->context, g.name, &n->graph) != QNN_SUCCESS) return bad("no graph in the prepared model");
    n->in.resize(size_t(n->frames) * kFeatures);
    n->out.resize(n->dim);
    v1(n->input).memType = QNN_TENSORMEMTYPE_RAW;
    v1(n->input).clientBuf = {n->in.data(), uint32_t(n->in.size() * sizeof(float))};
    v1(n->output).memType = QNN_TENSORMEMTYPE_RAW;
    v1(n->output).clientBuf = {n->out.data(), uint32_t(n->out.size() * sizeof(float))};
    burst(n);
    return n;
}

int frames(const Npu *npu) { return npu->frames; }
int dim(const Npu *npu) { return npu->dim; }

bool embed(Npu *n, const float *features, int count, float *out) {
    if (count < 1 || count > n->frames) return false;
    std::lock_guard<std::mutex> guard(n->lock);
    // Repeated to fill the model's frames.
    for (int done = 0; done < n->frames; done += count)
        std::memcpy(n->in.data() + size_t(done) * kFeatures, features,
                    size_t(std::min(count, n->frames - done)) * kFeatures * sizeof(float));
    if (n->qnn.graphExecute(n->graph, &n->input, 1, &n->output, 1, nullptr, nullptr) != QNN_SUCCESS) return false;
    std::copy(n->out.begin(), n->out.end(), out);
    return true;
}

void close(Npu *n) {
    if (!n) return;
    if (n->powered && n->perf.destroyPowerConfigId) n->perf.destroyPowerConfigId(n->powerId);
    if (n->context) n->qnn.contextFree(n->context, nullptr);
    if (n->device && n->qnn.deviceFree) n->qnn.deviceFree(n->device);
    if (n->backend) n->qnn.backendFree(n->backend);
    if (n->sysContext) n->sys.systemContextFree(n->sysContext);
    // The libraries stay loaded: unloading QNN's isn't safe while its threads wind down.
    delete n;
}

}  // namespace qnn_voice
