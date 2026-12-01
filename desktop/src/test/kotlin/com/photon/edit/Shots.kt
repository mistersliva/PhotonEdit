package com.photon.edit

import com.photon.edit.ui.Files
import com.photon.edit.ui.editor.*
import com.photon.edit.ui.home.DesktopHome
import com.photon.edit.model.*
import com.photon.edit.data.MediaTools
import android.net.Uri
import kotlinx.coroutines.runBlocking
import java.io.File
import javax.swing.SwingUtilities

/** Ручной прогон интерфейса: gradlew :desktop:shots -Pout=папка -Pmedia=папка. */
fun main() = runBlocking<Unit> {
    val out = File(System.getProperty("shots.out")).apply { mkdirs() }
    val media = File(System.getProperty("shots.media")).listFiles()!!.filter { it.extension == "mp4" }.sortedBy { it.name }
    val app = PhotonApp.instance
    fun <T> ui(f: () -> T): T { var r: T? = null; SwingUtilities.invokeAndWait { r = f() }; @Suppress("UNCHECKED_CAST") return r as T }

    val clips = media.take(3).map { MediaTools.probe(app, Uri.fromFile(it))!! }
    val p = Project(name = "Мой эдит", ratio = Ratio.R16_9, clips = clips.mapIndexed { i, m -> Clip(media = m, trimStart = 2000, trimEnd = 5000 + i * 700L, fill = true) },
        layers = listOf(Layer(kind = LayerKind.TEXT, start = 800, duration = 2400, text = textPresets[5].spec.copy(text = "Photon"))),
        audio = listOf(AudioItem(kind = AudioKind.MUSIC, uri = Uri.fromFile(media[3]).toString(), name = "Музыка", sourceMs = 20000, start = 0, trimEnd = 9000)))
    app.store.saveNow(p)

    val home = Stage(1600, 950) { DesktopHome(mutableListOf()) {} }
    home.run(1500); home.shot(File(out, "home.png")); home.close()

    val s = ui { EditorState(p.id) }
    val st = Stage(1600, 950) { DesktopEditor(s) {} }
    st.run(3500); st.shot(File(out, "e0.png"))
    ui { s.vm.seek(1500) }; st.run(1200); st.shot(File(out, "e1.png"))
    ui { s.vm.select(Selection(SelKind.LAYER, s.vm.project.layers[0].id)) }; st.run(700); st.shot(File(out, "text.png"))
    ui { s.vm.select(Selection(SelKind.CLIP, s.vm.project.clips[1].id)); s.tab = LeftTab.EFFECTS }; st.run(3500); st.shot(File(out, "fx.png"))
    ui { s.vm.tryEffect("halo") }; st.run(1500); st.shot(File(out, "trial.png"))
    println("play time ${s.vm.time} playing ${s.vm.playing}")
    ui { s.vm.endTrial(); s.tab = LeftTab.TRANSITIONS; s.vm.panel = Panel.SPEED }; st.run(3500); st.shot(File(out, "tr.png")); st.run(500); st.shot(File(out, "tr2.png"))
    ui { s.vm.panel = Panel.MOTION }; st.run(600); st.shot(File(out, "motion.png"))
    ui { s.tab = LeftTab.TEXT }; st.run(900); st.shot(File(out, "tl.png"))
    ui { s.tab = LeftTab.AUDIO; s.vm.select(Selection(SelKind.AUDIO, s.vm.project.audio[0].id)) }; st.run(700)
    ui { s.vm.detectBeats() }; st.run(3000); ui { s.vm.panel = Panel.BEATS }; st.run(500); st.shot(File(out, "beats.png"))
    ui { s.tab = LeftTab.BEATS }; st.run(400); st.shot(File(out, "beatedit.png"))
    ui { s.help = true }; st.run(400); st.shot(File(out, "help.png")); ui { s.help = false }
    ui { s.exporting = true }; st.run(500); st.shot(File(out, "export.png")); ui { s.exporting = false }

    // Воспроизведение: сколько кадров доходит до экрана и ровно ли идёт время.
    ui { s.vm.seek(0); s.vm.toggle() }
    var frames = 0; var last: Any? = null; val t0 = System.currentTimeMillis()
    while (System.currentTimeMillis() - t0 < 5000) { st.run(4); val f = s.vm.engine.frame; if (f !== last) { frames++; last = f } }
    println("за 5 с: кадров $frames, время ${s.vm.time}")
    ui { s.vm.pause() }

    // Мышь на ленте
    st.run(300)
    val tb = s.timelineBounds
    val y = tb.top + 50
    ui { s.vm.select(null); s.tab = LeftTab.MEDIA; s.fitAll() }; st.run(300)
    fun x(ms: Long) = tb.left + EditorState.ANCHOR + (ms - s.scroll) * s.zoom
    st.click(x(1000), y); println("выбран клип: ${s.vm.selClip?.id == s.vm.project.clips[0].id}")
    val d0 = s.vm.project.clips[0].duration
    val e0 = x(s.vm.project.spans[0].visualEnd)
    st.dragTo(e0 + 7, y, e0 - 60, y); println("обрезка справа: $d0 -> ${s.vm.project.clips[0].duration}")
    val h0 = x(0)
    st.dragTo(h0 - 7, y, h0 + 50, y); println("обрезка слева: -> ${s.vm.project.clips[0].duration}, trimStart ${s.vm.project.clips[0].trimStart}")
    ui { s.vm.stretchMode = true }
    val e1 = x(s.vm.project.spans[0].visualEnd); val b1 = s.vm.project.clips[0]
    st.dragTo(e1 + 7, y, e1 + 80, y); println("растяг: ${b1.duration}/${b1.speed} -> ${s.vm.project.clips[0].duration}/${s.vm.project.clips[0].speed}")
    ui { s.vm.stretchMode = false; s.vm.select(null) }
    val ids = s.vm.project.clips.map { it.id }
    st.dragTo(x(s.vm.project.spans[0].visualStart + 300), y, x(s.vm.project.spans[2].visualEnd - 100), y); println("перестановка: ${s.vm.project.clips.map { ids.indexOf(it.id) }}")
    val z = s.zoom; st.wheel(tb.left + 600, y, -1f, true); println("масштаб $z -> ${s.zoom}")
    st.dragTo(tb.left + 300, tb.top + 10, tb.left + 700, tb.top + 10); println("луч ${s.vm.time}")
    st.click(x(s.vm.time), y, right = true); st.run(400); st.shot(File(out, "menu.png"))
    s.let { ui { s.vm.select(null) } }
    st.click(800f, 300f); st.run(200)
    // Перетаскивание из медиатеки
    val n = s.vm.project.clips.size
    st.dragTo(150f, 170f, tb.left + 500, tb.top + 50); st.run(900); println("из медиатеки: $n -> ${s.vm.project.clips.size}")
    st.shot(File(out, "end.png"))
    ui { s.close() }; st.run(200)
    System.exit(0)
}
