plugins {
    id("com.android.asset-pack")
}

// The Hebrew speech model, for the Google Play version (a bundle's base is
// capped at 200MB): installed with the app, read from its assets as when
// it's built in. Its file is put in src/main/assets/models by the app's
// preparePackedModel (gitignored).
assetPack {
    packName.set("whispermodel")
    dynamicDelivery {
        deliveryType.set("install-time")
    }
}
