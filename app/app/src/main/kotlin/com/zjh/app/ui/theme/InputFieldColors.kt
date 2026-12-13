package com.zjh.app.ui.theme

import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
fun peeperTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = Color.Black,
    unfocusedTextColor = Color.Black,
    disabledTextColor = Color(0xFF8A8A8A),
    focusedContainerColor = Color.White,
    unfocusedContainerColor = Color.White,
    disabledContainerColor = Color(0xFFEDEDED),
    cursorColor = Color.Black,
    focusedBorderColor = Color(0xFF1B5E4A),
    unfocusedBorderColor = Color(0xFF8FA39B),
    errorBorderColor = Color(0xFFB3261E),
    focusedLabelColor = Color(0xFF1B5E4A),
    unfocusedLabelColor = Color(0xFF4A5A54),
    errorLabelColor = Color(0xFFB3261E),
    focusedPlaceholderColor = Color(0xFF6B7873),
    unfocusedPlaceholderColor = Color(0xFF6B7873),
    focusedSupportingTextColor = Color(0xFF44514C),
    unfocusedSupportingTextColor = Color(0xFF44514C),
    errorSupportingTextColor = Color(0xFFB3261E),
    focusedTrailingIconColor = Color(0xFF1B5E4A),
    unfocusedTrailingIconColor = Color(0xFF44514C),
)
