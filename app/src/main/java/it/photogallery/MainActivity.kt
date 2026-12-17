package it.photogallery

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import it.photogallery.ui.GalleryViewModel
import it.photogallery.ui.MainScreen
import it.photogallery.ui.theme.TimelineGalleryTheme
import it.photogallery.ui.viewer.SingleUriViewer

class MainActivity : ComponentActivity() {

    private val vm: GalleryViewModel by viewModels()

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            vm.refresh(startScan = true)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestBasicPermissions()

        // Apertura di un singolo file da un'altra app: l'app si comporta da visualizzatore.
        val externalUri = if (intent?.action == Intent.ACTION_VIEW) intent?.data else null

        setContent {
            TimelineGalleryTheme {
                var showExternal by rememberSaveable { mutableStateOf(externalUri != null) }
                if (externalUri != null && showExternal) {
                    SingleUriViewer(uri = externalUri, onClose = { showExternal = false })
                } else {
                    MainScreen(vm)
                }
            }
        }
    }

    private fun requestBasicPermissions() {
        val needed = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed += Manifest.permission.READ_MEDIA_IMAGES
            needed += Manifest.permission.READ_MEDIA_VIDEO
        } else {
            needed += Manifest.permission.READ_EXTERNAL_STORAGE
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                needed += Manifest.permission.WRITE_EXTERNAL_STORAGE
            }
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) permissionLauncher.launch(missing.toTypedArray())
    }
}
