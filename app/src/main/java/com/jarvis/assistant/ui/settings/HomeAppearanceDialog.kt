package com.jarvis.assistant.ui.settings

import android.content.Context
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.ui.home.HomeAppearance

object HomeAppearanceDialog {
    fun show(context: Context) {
        val preferences = JarvisApp.instance.preferences
        MaterialAlertDialogBuilder(context)
            .setTitle("Home Avatar & Orbs")
            .setSingleChoiceItems(
                HomeAppearance.labels.toTypedArray(),
                HomeAppearance.keys.indexOf(preferences.orbAnimation)
            ) { dialog, which ->
                preferences.orbAnimation = HomeAppearance.keys[which]
                dialog.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
