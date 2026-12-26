package com.example.hermes.atelier.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.example.hermes.atelier.AtelierViewModel
import com.example.hermes.atelier.data.Notebook
import com.example.hermes.atelier.supportsFor

private const val ZIP = "application/zip"

/** Asks what the story will be developed with, then hands over one zip file. */
@Composable
fun ColumnScope.ExportScreen(vm: AtelierViewModel, book: Notebook) {
    val context = LocalContext.current
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    var made by rememberSaveable { mutableStateOf<Uri?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP)) { to ->
        val from = made
        if (to != null && from != null) vm.copyTo(from, to)
    }
    val left = book.progress?.left.orEmpty().size
    Header("Exporter", book.story.title, book.story, vm::back)
    Middle {
        Text("Avec quoi vas-tu continuer ?", style = Type.Heading, color = palette.ink)
        if (left > 0) Text("Il reste ${if (left > 1) "$left points" else "1 point"} avant que le plan soit complet. Tu peux exporter quand même : la liste sera dans le document.",
            style = Type.Body, color = palette.muted)
        supportsFor(book.story.format).forEach { (id, name, what) -> Item(name, { chosen = id }, detail = what, bordered = true, chosen = chosen == id) }
        Text("Chaque export contient aussi le document à lire. Le fichier n'est plus protégé par l'app une fois partagé.", style = Type.Small, color = palette.muted)
    }
    Bottom {
        Tap("Partager", {
            chosen?.let { support ->
                vm.export(support) { uri, name ->
                    val send = Intent(Intent.ACTION_SEND).setType(ZIP).putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, name)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    send.clipData = ClipData.newRawUri(name, uri)
                    context.startActivity(Intent.createChooser(send, null))
                }
            }
        }, Modifier.fillMaxWidth(), enabled = chosen != null && !vm.busy)
        Tap("Enregistrer sur le téléphone", { chosen?.let { support -> vm.export(support) { uri, name -> made = uri; save.launch(name) } } },
            Modifier.fillMaxWidth(), Look.Soft, enabled = chosen != null && !vm.busy)
    }
}
