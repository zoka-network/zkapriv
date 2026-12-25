package com.zoka.zkapriv

import android.app.Application
import android.content.Context
import com.zoka.zkapriv.network.nativebridge.CheckpointTrust
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class ZkaPrivApplication : Application() {

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        // Lo primero del proceso, antes que los proveedores y cualquier hilo que
        // cargue el motor: el bloque 1 y las claves que firman los checkpoints de
        // la mainnet (nada en la testnet).
        CheckpointTrust.install(base.noBackupFilesDir)
    }

    override fun onCreate() {
        super.onCreate()
        android.util.Log.d("ZkaPrivApp", "Application created")
    }
}
