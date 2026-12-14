package id.smartwimbox.ui.openui

import com.openui.compose.OpenUILibrary
import id.smartwimbox.AppOpenUI
import id.smartwimbox.ui.components.AnswerComponent

// Dibuat sekali. AppOpenUI dibuat KSP dari semua anotasi di modul :app (komponen, aksi, tool).
// File ini harus bebas kelas Android di tingkat atas: openuiExportSpec memuatnya di JVM (PRD §26.8).
val AppLibrary: OpenUILibrary = OpenUILibrary(AppOpenUI, root = AnswerComponent)
