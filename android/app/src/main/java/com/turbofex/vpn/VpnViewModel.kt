package com.turbofex.vpn

import android.app.Application
import androidx.lifecycle.AndroidViewModel

class VpnViewModel(app: Application) : AndroidViewModel(app) {
    val controller = VpnController(app.applicationContext)
}
