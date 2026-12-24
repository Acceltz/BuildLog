package co.buildlog.app

import android.app.Application
import android.util.Log
import androidx.work.Configuration

/**
 * La app. Lo primero es [Support.install] (0.33.2: antes iba al final de MainActivity y un cierre al abrir no quedaba guardado). También
 * configura WorkManager (subidas y recordatorios en segundo plano): con el teléfono sin espacio, WorkManager no
 * puede abrir su base y cerraba la app al abrirla («The file system on the device is in a bad state», etapa 3). Así, sin espacio
 * la app abre igual (avisa [NoSpace.OPEN]) y lo de segundo plano espera a que haya espacio.
 */
class App : Application(), Configuration.Provider {
    override fun onCreate() { super.onCreate(); Support.install(this) }
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setInitializationExceptionHandler { e -> Log.w("BuildLog", "WorkManager no pudo empezar (¿sin espacio?)", e) }
            .build()
}
