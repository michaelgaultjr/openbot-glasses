package com.thegaultfamily.openbotglasses

import android.app.Activity
import android.os.Bundle
import android.content.Intent
import com.macedonga.visor.kit.VoiceLaunch

class VoiceActivity:Activity() {
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        if (Store(this).enabled && VoiceLaunch.request(intent) != null) {
            startForegroundService(Intent(this,BridgeService::class.java).setAction(VoiceLaunch.ACTION)
                .putExtra(VoiceLaunch.EXTRA_REQUEST,intent.getStringExtra(VoiceLaunch.EXTRA_REQUEST)))
        } else startActivity(Intent(this,MainActivity::class.java))
        finish()
    }
}
