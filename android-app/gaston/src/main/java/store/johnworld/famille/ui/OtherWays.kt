package store.johnworld.famille.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import store.johnworld.famille.GastonState
import store.johnworld.famille.Session
import store.johnworld.famille.TicketFiles
import store.johnworld.famille.leaveTicket
import store.johnworld.famille.readTicket

/**
 * The phone's camera, files and barcode scanner. Kept above the tabs: the phone may close the app while its camera is
 * open, and the photo is then found again on return, once the parent's session is back.
 */
@Composable
fun rememberOtherWays(state: GastonState, shared: Uri?, onShared: () -> Unit, act: Act): OtherWays {
    val context = LocalContext.current
    val files = remember { TicketFiles(context.applicationContext) }
    var waiting by rememberSaveable { mutableStateOf<Uri?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken -> if (taken) waiting = files.photo() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) waiting = it }

    LaunchedEffect(shared) { if (shared != null) { waiting = shared; onShared() } }
    LaunchedEffect(waiting, state.session) {
        val uri = waiting ?: return@LaunchedEffect
        if (state.session != Session.SignedIn) return@LaunchedEffect
        waiting = null
        act { readTicket(fromCamera = files.isPhoto(uri)) { files.load(uri) } }
    }

    fun open(launch: () -> Unit) {
        act { leaveTicket() }
        try { launch() } catch (_: ActivityNotFoundException) { act { say("Ce téléphone n’a pas d’application pour cela.") } }
    }
    return OtherWays(
        photo = { open { camera.launch(files.photoPlace()) } },
        file = { open { picker.launch(arrayOf("application/pdf", "image/*")) } },
        barcode = { onCode ->
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E).build()
            GmsBarcodeScanning.getClient(context, options).startScan()
                .addOnSuccessListener { code -> onCode(code.rawValue.orEmpty()) }
                .addOnFailureListener { act { say("Le scanner n’est pas disponible pour l’instant. Écrivez le nom de l’article.") } }
        },
    )
}
