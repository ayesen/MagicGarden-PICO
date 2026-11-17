package com.ivory.magicgardenspatial.ui.designsystem

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.design.TextField
import com.pico.spatial.ui.design.TextFieldDefaults

/**
 * The only text input the panels use. It passes the [GardenField] pairs to the SDK field for both of
 * its fills (rest and focused), so the typed text and the placeholder always match the background.
 */
@Composable
fun GardenTextField(value: String, onValueChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier,
    enabled: Boolean = true) {
    TextField(value = value, onValueChange = onValueChange, enabled = enabled, singleLine = true,
        colors = TextFieldDefaults.textFieldColors(textColor = GardenField.Text,
            backgroundColor = GardenField.Rest.background, focusedColor = GardenField.Focused.background,
            placeholderColor = GardenField.Placeholder),
        placeholder = { Text(placeholder, color = GardenField.Placeholder) }, modifier = modifier)
}
