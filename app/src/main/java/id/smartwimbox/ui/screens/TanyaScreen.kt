package id.smartwimbox.ui.screens

import id.smartwimbox.R
import id.smartwimbox.i18n.tr

import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.gestures.scrollBy
import kotlinx.coroutines.flow.sample
import id.smartwimbox.ui.components.Skeleton
import id.smartwimbox.ui.components.SwLoader
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import id.smartwimbox.data.db.ChatMessageEntity
import id.smartwimbox.domain.Fmt
import id.smartwimbox.ui.AnswerView
import id.smartwimbox.ui.AppViewModel
import id.smartwimbox.ui.SwSheet
import id.smartwimbox.ui.components.BtnKind
import id.smartwimbox.ui.components.CmdRow
import id.smartwimbox.ui.components.HRule
import id.smartwimbox.ui.components.Module
import id.smartwimbox.ui.components.SwButton
import id.smartwimbox.ui.theme.Sw
import id.smartwimbox.ui.theme.SwShapes
import id.smartwimbox.ui.theme.SwType

/**
 * Tab Tanya: percakapan per router, jawaban dirender sebagai komponen native.
 *
 * Performa (docs/PERF.md): layar ini TIDAK membaca isi streaming. Hanya [LiveAnswer] yang berlangganan source
 * yang sedang mengalir, jadi tiap token hanya me-recompose item itu. Input punya state sendiri ([AskBar]) supaya
 * mengetik tidak me-recompose daftar pesan.
 */
@Composable
fun TanyaScreen(vm: AppViewModel) {
    val c = Sw.c
    val active by vm.active.collectAsStateWithLifecycle()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val total by vm.messageCount.collectAsStateWithLifecycle()
    val streamingState = vm.streaming.collectAsStateWithLifecycle()
    val tid by vm.threadId.collectAsStateWithLifecycle()
    val pin by vm.pinSuggestion.collectAsStateWithLifecycle()
    val thread by vm.thread.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val r = active ?: run { EmptyRouter(vm); return }
    var suggestions by remember(r.id) { mutableStateOf(id.smartwimbox.domain.chat.Recommender.DEFAULTS.map { id.smartwimbox.domain.chat.Recommender.CHIP.getValue(it) }) }
    var threadsOpen by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    // Hanya id pesan live (berubah 2x per jawaban), bukan source-nya.
    val liveId by remember(tid) { derivedStateOf { streamingState.value?.takeIf { it.threadId == tid }?.messageId } }
    val liveIsFinal = liveId != null && messages.any { it.id == liveId }
    val showLive = liveId != null && !liveIsFinal
    androidx.compose.runtime.SideEffect { id.smartwimbox.util.UiPerf.recompose("tanya_screen") }

    // Bagian 5: chip dari kebiasaan + saran kontekstual; dihitung ulang saat pesan bertambah atau chip disembunyikan.
    LaunchedEffect(r.id, messages.size, prefs.hiddenChips) { runCatching { suggestions = vm.chips().map { it.text } } }
    // Cache /ppp secret (tanpa password) disegarkan saat Tanya dibuka, supaya "cek budi" dicari instan dari cache.
    LaunchedEffect(r.id) { vm.warmClients() }

    // Ikuti bawah hanya bila pengguna belum menggulir ke atas. Tanpa animasi, paling sering ~10x/dtk.
    var follow by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        list.interactionSource.interactions.collect { if (it is androidx.compose.foundation.interaction.DragInteraction.Start) follow = false }
    }
    LaunchedEffect(list) {
        snapshotFlow { list.canScrollForward }.collect { more -> if (!more) follow = true }
    }
    LaunchedEffect(list, tid) {
        // Kunci = id pesan terakhir (bukan jumlah: jendela 20 pesan membuat jumlah tetap saat pesan baru masuk).
        // canScrollForward ikut dipantau: kartu yang membesar setelah data masuk tetap diikuti sampai bawah.
        snapshotFlow { listOf(messages.lastOrNull()?.id, streamingState.value?.messageId, streamingState.value?.source?.length ?: 0, list.canScrollForward) }
            .sample(100)
            .collect {
                if (follow && list.layoutInfo.totalItemsCount > 0 && list.canScrollForward) {
                    list.scroll { scrollBy(100_000f) }
                    id.smartwimbox.util.UiPerf.recompose("ui_scroll")
                }
            }
    }
    // Paginasi: sampai di atas dan masih ada pesan lama → muat 20 lagi.
    LaunchedEffect(list, total) {
        snapshotFlow { list.firstVisibleItemIndex == 0 && list.layoutInfo.totalItemsCount > 0 }
            .collect { top -> if (top && total > messages.size && !follow) vm.loadOlder() }
    }

    androidx.compose.runtime.CompositionLocalProvider(id.smartwimbox.ui.components.LocalDemoMode provides prefs.demoMode) {
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (tid == null) tr(R.string.s_percakapan_baru_1b28f) else thread?.title ?: tr(R.string.s_percakapan_807cf), style = SwType.title, color = c.ink,
                modifier = Modifier.weight(1f), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            // Bagian 3: Baru · Bersihkan (Urungkan 5 dtk) · Riwayat (disembunyikan di mode "Jangan simpan").
            SwButton(tr(R.string.s_baru_5356c), { vm.newThread() }, small = true, icon = id.smartwimbox.ui.components.SwIcon.plus)
            if (tid != null) {
                Spacer(Modifier.width(6.dp))
                SwButton(tr(R.string.s_bersihkan_0f994), { vm.clearThread() }, small = true)
            }
            if (prefs.chatMode != "off") {
                Spacer(Modifier.width(6.dp))
                SwButton(tr(R.string.s_riwayat_bdeac), { threadsOpen = true }, small = true, icon = id.smartwimbox.ui.components.SwIcon.riwayat)
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(), state = list,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (total > messages.size) {
                item(key = "older", contentType = "older") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        SwButton(tr(R.string.s_muat_pesan_sebelumnya_24a98, minOf(AppViewModel.PAGE, total - messages.size)), { vm.loadOlder() }, small = true)
                    }
                }
            }
            if ((thread?.summaryUpTo ?: 0) > 0) {
                item(key = "compacted", contentType = "compacted") {
                    Text(
                        tr(R.string.s_pesan_sebelumnya_diringkas_untuk_ai_96af5),
                        style = SwType.monoSmall, color = c.ink3,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    )
                }
            }
            if (messages.isEmpty() && !showLive) {
                item(key = "empty", contentType = "empty") {
                    Column(Modifier.padding(vertical = 24.dp)) {
                        Text(tr(R.string.s_tanya_soal_dac29, r.name), style = SwType.hero, color = c.ink)
                        Text(tr(R.string.s_jawaban_tampil_sebagai_layar_angka_5ece5), style = SwType.body, color = c.ink2, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            items(messages, key = { it.id }, contentType = { it.role + ":" + it.origin }) { m -> MessageItem(vm, m, r.readOnly) }
            if (showLive) {
                item(key = "live-" + liveId, contentType = "live") { LiveAnswer(vm, streamingState, r.readOnly) }
            }
        }
        pin?.let { q ->
            Module("SARAN", modifier = Modifier.padding(horizontal = 12.dp)) {
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(tr(R.string.s_sering_ditanyakan_sematkan_ke_pantau_c22d9, q), style = SwType.small, color = c.ink, modifier = Modifier.weight(1f))
                    SwButton(tr(R.string.s_sematkan_6fb4b), { vm.pin(q) }, small = true, kind = BtnKind.Primary)
                    SwButton(tr(R.string.s_nanti_b96e0), { vm.pinSuggestion.value = null }, small = true)
                }
            }
        }
        AskBar(vm, suggestions, running = liveId != null) { follow = true }
    }
    if (threadsOpen) ThreadsSheet(vm) { threadsOpen = false }
    }
}

/** Jawaban yang sedang di-stream: satu-satunya bagian yang recompose per source baru. */
@Composable
private fun LiveAnswer(vm: AppViewModel, streaming: androidx.compose.runtime.State<id.smartwimbox.domain.chat.Streaming?>, readOnly: Boolean) {
    val live = streaming.value ?: return
    androidx.compose.runtime.SideEffect { id.smartwimbox.util.UiPerf.recompose("msg_live") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AssistantDot()
            Text(tr(R.string.s_smartwimbox_7ddb9) + live.status, style = SwType.monoSmall, color = Sw.c.ink3, modifier = Modifier.weight(1f, fill = false))
            SwLoader()
        }
        // Panel proses agent (① maksud ② rencana ③ kode) di atas UI yang mulai tampil (④).
        live.trace?.let { id.smartwimbox.ui.components.ProcessPanel(it, live.code, live = true) }
        if (live.source.isNotBlank()) {
            AnswerView(vm, live.source, streaming = true, readOnly = readOnly, keepKey = "msg:" + live.messageId)
        } else if (live.trace == null) {
            Skeleton(height = 34.dp, widthFraction = 0.55f); Skeleton(widthFraction = 0.8f)
        }
    }
}

/** Chip saran + kolom tanya. State input ada di sini, jadi mengetik tidak me-recompose daftar pesan. */
@Composable
private fun AskBar(vm: AppViewModel, suggestions: List<String>, running: Boolean, onSend: () -> Unit) {
    val c = Sw.c
    var input by rememberSaveable { mutableStateOf("") }
    val prefill by vm.prefill.collectAsStateWithLifecycle()
    LaunchedEffect(prefill) { prefill?.let { input = it; vm.prefill.value = null } }
    // T4: prefetch spekulatif snapshot router saat mengetik (debounce 400 ms, tanpa LLM).
    LaunchedEffect(input.length >= 3) { if (input.length >= 3) { kotlinx.coroutines.delay(400); vm.prefetchSnapshot() } }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let { input = it }
    }
    fun send(text: String) { if (text.isNotBlank()) { onSend(); vm.ask(text); input = "" } }
    Column(Modifier.background(c.paper)) {
        CmdRow(suggestions, { s ->
            when {
                s == tr(R.string.s_cek_client_b5148) -> input = if (id.smartwimbox.i18n.L10n.isIndonesian) "cek " else "check "
                else -> { onSend(); vm.ask(s, source = "chip") }
            }
        }, Modifier.padding(horizontal = 14.dp), onLongPick = { vm.hideChip(it) })
        HRule(strong = true)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(SwShapes.button).background(c.card).border(1.dp, c.rule, SwShapes.button).padding(horizontal = 12.dp, vertical = 11.dp),
            ) {
                if (input.isEmpty()) Text(tr(R.string.s_tanya_router_trafik_atau_client_384ea), style = SwType.body, color = c.ink3)
                BasicTextField(
                    input, { input = it }, Modifier.fillMaxWidth().semantics { contentDescription = tr(R.string.s_pertanyaan_9ef06) },
                    textStyle = SwType.body.copy(color = c.ink), cursorBrush = SolidColor(c.ink), maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send(input) }),
                )
            }
            if (running) {
                SwButton(tr(R.string.s_berhenti_33732), { vm.cancelStream() }, kind = BtnKind.Danger, icon = id.smartwimbox.ui.components.SwIcon.stop)
            } else if (input.isBlank()) {
                SwButton(tr(R.string.s_suara_344c9), {
                    runCatching {
                        voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM).putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID"))
                    }
                }, icon = id.smartwimbox.ui.components.SwIcon.mic)
            } else {
                SwButton(tr(R.string.s_kirim_00d16), { send(input) }, kind = BtnKind.Primary, icon = id.smartwimbox.ui.components.SwIcon.send)
            }
        }
    }
}

@Composable
private fun MessageItem(vm: AppViewModel, m: ChatMessageEntity, readOnly: Boolean) {
    val c = Sw.c
    if (m.role == "user") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            Text(
                m.text, style = SwType.say, color = c.tapeInk,
                modifier = Modifier.widthIn(max = 300.dp).clip(SwShapes.bubble).background(c.tapeBg).padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        return
    }
    androidx.compose.runtime.SideEffect { id.smartwimbox.util.UiPerf.recompose("msg_old") }
    if (m.origin == "ai_error") {
        val info = remember(m.id) { id.smartwimbox.domain.chat.AiErrorInfo.fromJson(m.text) }
        if (info != null) {
            id.smartwimbox.ui.components.AiErrorCard(info, onRetry = { vm.retryAi(info) }, onTest = { vm.testModel() }, onSettings = { vm.showModelSettings() })
            return
        }
    }
    val trace = remember(m.id, m.traceJson) { id.smartwimbox.domain.agent.AgentTrace.fromJson(m.traceJson) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AssistantDot()
            Text(
                tr(R.string.s_smartwimbox_7ddb9) + Fmt.hm(m.createdAt) + when (m.origin) {
                    "fast" -> tr(R.string.s_langsung_dari_router_e1f6a)
                    "fallback" -> tr(R.string.s_ai_tidak_tersedia_jawaban_dasar_29ba5)
                    else -> ""
                },
                style = SwType.monoSmall, color = c.ink3, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
        }
        trace?.let { id.smartwimbox.ui.components.ProcessPanel(it) }
        AnswerView(
            vm, m.openUiSource, streaming = false, savedState = m.stateJson,
            onState = { vm.saveMessageState(m.id, it) },
            readOnly = readOnly,
            onFatal = { errs -> vm.repair(m.id, errs) },
            onSaveDashboard = { title -> vm.active.value?.let { vm.saveDashboard(it, title, m.openUiSource) } },
            keepKey = "msg:" + m.id,
        )
        if (m.origin == "fast" && m.text.isNotBlank()) {
            // Jawaban jalur cepat: tanpa model. Tawarkan model untuk penjelasan lebih lanjut.
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                // Bagian 4: Jelaskan = kirim ringkasan data yang tampil (disaring) ke AI, hanya saat ditekan.
                SwButton(tr(R.string.s_jelaskan_e1486), { vm.explain(m) }, small = true, icon = id.smartwimbox.ui.components.SwIcon.tanya)
                SwButton(tr(R.string.s_tanya_ai_lebih_lanjut_f3fb8), { vm.ask(m.text, forceLlm = true) }, small = true)
            }
        }
        if (m.origin == "agent" && !readOnly) id.smartwimbox.ui.components.FeedbackRow(m.feedback) { v, corr -> vm.feedback(m, v, corr) }
    }
}

/** Riwayat percakapan: ketuk = buka, geser = hapus (Urungkan 5 dtk), Hapus semua dengan konfirmasi. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun ThreadsSheet(vm: AppViewModel, onClose: () -> Unit) {
    val threads by vm.threads.collectAsStateWithLifecycle()
    var confirmAll by remember { mutableStateOf(false) }
    SwSheet(tr(R.string.s_percakapan_807cf), onClose) {
        if (threads.isEmpty()) Text(tr(R.string.s_belum_ada_percakapan_5e81a), style = SwType.body, color = Sw.c.ink2)
        threads.forEach { t ->
            androidx.compose.runtime.key(t.id) {
                val state = androidx.compose.material3.rememberSwipeToDismissBoxState(
                    confirmValueChange = { v -> if (v != androidx.compose.material3.SwipeToDismissBoxValue.Settled) { vm.deleteThread(t.id); true } else false },
                )
                androidx.compose.material3.SwipeToDismissBox(
                    state,
                    backgroundContent = {
                        Box(Modifier.fillMaxSize().background(Sw.c.critBg).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterEnd) {
                            Text(tr(R.string.s_hapus_9d053), style = SwType.small, color = Sw.c.crit)
                        }
                    },
                ) {
                    Row(
                        Modifier.fillMaxWidth().background(Sw.c.paper).heightIn(min = 52.dp)
                            .clickable(role = Role.Button) { vm.threadId.value = t.id; onClose() }.padding(vertical = 6.dp)
                            .semantics { contentDescription = tr(R.string.s_percakapan_geser_untuk_menghapus_6c8b8, t.title) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(t.title, style = SwType.body, color = Sw.c.ink, modifier = Modifier.weight(1f), maxLines = 1)
                        if (t.summary.isNotBlank()) Text(tr(R.string.s_diringkas_c3a1e), style = SwType.monoSmall, color = Sw.c.ink3)
                        Text(Fmt.ago(t.updatedAt), style = SwType.monoSmall, color = Sw.c.ink3)
                    }
                }
            }
            HRule()
        }
        if (threads.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            if (!confirmAll) {
                SwButton(tr(R.string.s_hapus_semua_b0851), { confirmAll = true }, Modifier.fillMaxWidth(), kind = BtnKind.Danger)
            } else {
                Text(tr(R.string.s_hapus_percakapan_untuk_router_ini_ceec8, threads.size), style = SwType.small, color = Sw.c.ink)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SwButton(tr(R.string.s_batal_14335), { confirmAll = false })
                    SwButton(tr(R.string.s_ya_hapus_semua_01f25), { vm.deleteAllThreads(); confirmAll = false; onClose() }, kind = BtnKind.Danger)
                }
            }
        }
    }
}

/** Titik pink 8dp di depan nama asisten (isi aksen, bukan teks). */
@Composable
private fun AssistantDot() {
    Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Sw.c.accent))
}
