package com.huabi.lens.ui.backup

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.huabi.lens.applyEdgeToEdge
import com.huabi.lens.applyTheme
import com.huabi.lens.ui.HuabiHomeTheme

/** Compose host for the local Backup & restore centre. */
class BackupActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        applyTheme(this)
        applyEdgeToEdge(this)
        super.onCreate(savedInstanceState)
        setContent {
            HuabiHomeTheme {
                BackupRoute(onClose = { finish() })
            }
        }
    }
}
