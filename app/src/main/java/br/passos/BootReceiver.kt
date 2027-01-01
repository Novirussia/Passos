package br.passos

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Religa o contador depois de reiniciar o celular ou atualizar o app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            // Veiculo marcado antes de desligar nao vale mais.
            StepStore(context).vehicleSince = 0
        }
        StepService.ensure(context)
    }
}
