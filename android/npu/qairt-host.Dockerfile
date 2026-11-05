# Qualcomm's desktop tools (QAIRT) for build-speakers.sh: they need Ubuntu
# 22.04 on x86-64 and its Python 3.10, with the packages their converter uses.
FROM --platform=linux/amd64 ubuntu:22.04
ENV DEBIAN_FRONTEND=noninteractive
RUN apt-get update && apt-get install -y --no-install-recommends python3 python3-venv python3-pip libpython3.10 libatomic1 libc++1 libc++abi1 && rm -rf /var/lib/apt/lists/*
RUN python3 -m venv /venv && /venv/bin/pip install --no-cache-dir numpy==1.26.4 onnx==1.16.1 onnxruntime==1.18.0 pyyaml==6.0.1 packaging==24.0 aenum==3.1.15 mako==1.1.0 typing-extensions==4.14.0 pydantic==2.8.2
ENV PATH=/venv/bin:$PATH
