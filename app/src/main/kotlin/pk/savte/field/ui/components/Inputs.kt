package pk.savte.field.ui.components

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import pk.savte.field.ui.theme.Field

@Composable
fun FieldInput(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    problem: String? = null,
    placeholder: String? = null,
    singleLine: Boolean = true,
    style: TextStyle = Field.type.bodyLarge,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    actions: KeyboardActions = KeyboardActions.Default,
    transform: VisualTransformation = VisualTransformation.None,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = Field.colors
    val below = problem ?: hint
    OutlinedTextField(
        value, onChange, modifier.fillMaxWidth(), textStyle = style, singleLine = singleLine, minLines = if (singleLine) 1 else 2, maxLines = if (singleLine) 1 else 5,
        label = { Text(label) }, placeholder = placeholder?.let { { Text(it, style = style) } }, isError = problem != null, supportingText = below?.let { { Text(it) } },
        keyboardOptions = keyboard, keyboardActions = actions, visualTransformation = transform, trailingIcon = trailing, shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = c.ink, unfocusedTextColor = c.ink, focusedBorderColor = c.accent, unfocusedBorderColor = c.line, focusedLabelColor = c.accent,
            unfocusedLabelColor = c.muted, cursorColor = c.accent, focusedPlaceholderColor = c.muted.copy(alpha = 0.7f), unfocusedPlaceholderColor = c.muted.copy(alpha = 0.7f),
            focusedSupportingTextColor = c.muted, unfocusedSupportingTextColor = c.muted,
        ),
    )
}
