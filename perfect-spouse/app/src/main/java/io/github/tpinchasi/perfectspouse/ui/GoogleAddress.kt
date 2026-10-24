package io.github.tpinchasi.perfectspouse.ui

import android.content.Intent
import android.provider.ContactsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import io.github.tpinchasi.perfectspouse.Sharing

/**
 * Android's picker for one email address from the contacts: with no
 * permission to read contacts, the app sees only the address picked. (A
 * contact card picked whole shows the app its name, not its phone numbers
 * or addresses: tried on the emulator, 20.10.2026.) Gives the address, or
 * nothing if the user backed out.
 */
@Composable
fun rememberEmailPicker(onPicked: (String) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data ?: return@rememberLauncherForActivityResult
        runCatching {
            context.contentResolver.query(uri, arrayOf(ContactsContract.CommonDataKinds.Email.ADDRESS), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.trim()?.takeIf { it.isNotEmpty() }?.let(onPicked)
            }
        }
    }
    return { runCatching { launcher.launch(Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Email.CONTENT_URI)) } }
}

/** A person's Google address: typed, or picked from their contact card. `required`: inviting
 *  them needs it, so an empty or wrong one is shown as missing. */
@Composable
fun GoogleAddressField(
    value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier,
    label: String = "כתובת Google (לא חובה)", note: String? = null, required: Boolean = false, pick: Boolean = true,
) {
    val picker = rememberEmailPicker(onChange)
    val wrong = value.isNotBlank() && !Sharing.isEmail(value)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        OutlinedTextField(
            value, { onChange(it.trim()) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(label) },
            placeholder = { Text("name@gmail.com") },
            isError = wrong || (required && value.isBlank()),
            // An address reads left to right, in a Hebrew screen too.
            textStyle = androidx.compose.material3.LocalTextStyle.current.copy(textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            supportingText = when {
                wrong -> { { Text("זו לא נראית כתובת מייל.") } }
                note != null -> { { Text(note) } }
                else -> null
            },
        )
        if (pick) TextButton(onClick = picker) { Text("בחירה מאנשי הקשר") }
    }
}
