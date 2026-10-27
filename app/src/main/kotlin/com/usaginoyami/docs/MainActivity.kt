package com.usaginoyami.docs

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.usaginoyami.theme.UsagiPalettes
import com.usaginoyami.theme.UsagiTheme

class MainActivity : ComponentActivity() {

    private val vm: DocsViewModel by viewModels()

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            // Mantém o acesso ao arquivo para reabrir pela lista de recentes.
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) {
                // nem todo provedor permite; abrir agora continua funcionando
            }
            vm.open(uri)
        }
    }

    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.refreshShelf(granted)
    }

    private fun hasFilesAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun askFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            permission.launch(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
    }

    // Ao voltar da tela de permissão (ou de outro app), atualiza a prateleira.
    override fun onResume() {
        super.onResume()
        vm.refreshShelf(hasFilesAccess())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        if (savedInstanceState == null) handleIntent(intent)

        setContent {
            var paletteIndex by rememberSaveable { mutableIntStateOf(0) }
            UsagiTheme(palette = UsagiPalettes.all[paletteIndex]) {
                DocsApp(
                    vm = vm,
                    onPick = { picker.launch(arrayOf("*/*")) },
                    onCyclePalette = { paletteIndex = (paletteIndex + 1) % UsagiPalettes.all.size },
                    onAskAccess = ::askFilesAccess,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    // "Abrir com Usagi Docs" vindo de outro app.
    private fun handleIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) intent.data?.let { vm.open(it) }
    }
}
