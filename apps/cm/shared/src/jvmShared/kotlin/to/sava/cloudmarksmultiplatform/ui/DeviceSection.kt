package to.sava.cloudmarksmultiplatform.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import to.sava.cloudmarksmultiplatform.app.DevicesState
import to.sava.cloudmarksmultiplatform.browse.mark
import to.sava.cloudmarksmultiplatform.settings.firstLineOf
import to.sava.cloudmarksmultiplatform.settings.parseDeviceName
import to.sava.cloudmarksmultiplatform.storage.DeviceColor
import to.sava.cloudmarksmultiplatform.sync.OtherDevice

/**
 * 設定の画面の「端末」の節の操作の入口。
 *
 * @property onNameChange この端末の名前を、渡したものに変える
 * @property onColorChange この端末の色を、渡したものに変える
 * @property onDelete ほかの端末を、端末の ID で消す
 */
internal class DeviceActions(
    val onNameChange: (String) -> Unit,
    val onColorChange: (DeviceColor) -> Unit,
    val onDelete: (String) -> Unit,
)

/**
 * 設定の画面の「端末」の節。見出し（[DEVICE_SECTION_TITLE]）、この端末の名前の欄（[DeviceNameField]）、この端末の色を選ぶ欄
 * （[DeviceColorField]）、ほかの端末の一覧（[OTHER_DEVICES_TITLE]。無ければ [NO_OTHER_DEVICES_NOTICE]）を、呼んだ側の並びにそのまま足す。
 * 名前と色は、保存の操作を要せずに反映する。
 *
 * ほかの端末を消せるなら（[DevicesState.canDelete]）、一覧の行に削除のボタンを出し、押したら確かめてから消す。
 * 消せなければ、そのことを一覧の下に誤りの色で出す。
 */
@Composable
internal fun DeviceSection(devices: DevicesState, actions: DeviceActions) {
    var confirming by remember { mutableStateOf<OtherDevice?>(null) }
    Text(DEVICE_SECTION_TITLE, style = MaterialTheme.typography.titleSmall)
    DeviceNameField(devices.ownName, actions.onNameChange)
    DeviceColorField(devices.ownDevice.color, actions.onColorChange)
    Text(OTHER_DEVICES_TITLE, style = MaterialTheme.typography.bodyMedium)
    if (devices.others.isEmpty()) {
        Text(
            text = NO_OTHER_DEVICES_NOTICE,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    devices.others.forEach { device ->
        OtherDeviceRow(
            device = device,
            onDelete = { confirming = device }.takeIf { devices.canDelete },
            deleting = device.id in devices.deleting,
        )
    }
    devices.deleteFailure?.let { MessageText(describeDeviceDeleteFailure(it), color = MaterialTheme.colorScheme.error) }
    confirming?.let { device ->
        DeleteConfirmationDialog(
            title = DELETE_DEVICE_TITLE,
            text = deleteDeviceConfirmation(device.file.name),
            canDelete = true,
            onConfirm = {
                confirming = null
                actions.onDelete(device.id)
            },
            onDismiss = { confirming = null },
        )
    }
}

/**
 * この端末の名前の欄。題は [DEVICE_NAME_LABEL]、初めはいまの名前 [name] を出す。改行とその後ろは受け付けない（[firstLineOf]）。
 *
 * 入れるたびに、前後の空白を除いて（[parseDeviceName]）[onChange] に渡す。空なら渡さずに、誤りの色にして [EMPTY_NAME_NOTICE] を添える
 * （いまの名前は、最後に渡した空でない名前のまま）。空でなければ [DEVICE_NAME_HINT] を添える。
 * [name] が欄の値と違う名前に替わったら、欄をその名前にする。
 */
@Composable
private fun DeviceNameField(name: String, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(name) }
    LaunchedEffect(name) {
        if (parseDeviceName(text) != name) text = name
    }
    val empty = parseDeviceName(text) == null
    OutlinedTextField(
        value = text,
        onValueChange = { input ->
            text = firstLineOf(input)
            parseDeviceName(input)?.let(onChange)
        },
        label = { Text(DEVICE_NAME_LABEL) },
        supportingText = { Text(if (empty) EMPTY_NAME_NOTICE else DEVICE_NAME_HINT) },
        isError = empty,
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * この端末の色を選ぶ欄。題は [DEVICE_COLOR_LABEL]、いまの色 [color] を丸と名前（[deviceColorName]）で出し、押すと色の一覧を開く。
 * 色を選ぶと一覧を閉じ、[onChange] に選んだ色を渡す。まだ色を決めていなければ（null）、丸も名前も出さず、題だけの空の欄にする。
 * 一覧の行は、画面全体と同じ表示の大きさで描く（[ScaledPopupContent]）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceColorField(color: DeviceColor?, onChange: (DeviceColor) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = color?.let(::deviceColorName).orEmpty(),
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(DEVICE_COLOR_LABEL) },
            leadingIcon = color?.let { { DeviceColorDot(it) } },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            ScaledPopupContent {
                DeviceColor.entries.forEach { choice ->
                    DropdownMenuItem(
                        text = { Text(deviceColorName(choice)) },
                        leadingIcon = { DeviceColorDot(choice) },
                        onClick = {
                            expanded = false
                            onChange(choice)
                        },
                    )
                }
            }
        }
    }
}

/**
 * ほかの端末の一覧の、端末 [device] の行。色の丸と名前、その下に最後に開いた日時（[lastOpenedAtLine]。無ければ出さない）、右端に削除のボタン。
 *
 * @param onDelete 削除のボタンを押したとき。消せないプラットフォームでは null で、ボタンを出さない
 * @param deleting 消している最中か。そうなら、削除のボタンを押せない
 */
@Composable
private fun OtherDeviceRow(device: OtherDevice, onDelete: (() -> Unit)?, deleting: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(SETTINGS_SPACING),
    ) {
        DeviceColorDot(device.mark.color)
        Column(Modifier.weight(1f)) {
            Text(device.file.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            device.file.opened?.at?.let { openedAt ->
                Text(
                    text = lastOpenedAtLine(openedAt),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        onDelete?.let { delete ->
            TextButton(
                onClick = delete,
                enabled = !deleting,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) {
                Text(DELETE_LABEL)
            }
        }
    }
}
