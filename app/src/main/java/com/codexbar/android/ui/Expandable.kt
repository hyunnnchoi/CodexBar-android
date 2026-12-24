package com.codexbar.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.semantics

/** A row that opens and closes what is below it. Screen readers say which of the two it is. */
fun Modifier.expandable(isOpen: Boolean, onToggle: () -> Unit): Modifier =
    clickable(role = Role.Button, onClick = onToggle).semantics {
        val toggle = { onToggle(); true }
        if (isOpen) collapse(action = toggle) else expand(action = toggle)
    }
