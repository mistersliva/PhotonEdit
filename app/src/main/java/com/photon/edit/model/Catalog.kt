package com.photon.edit.model

import com.photon.edit.R

class FilterDef(
    val id: String,
    val name: String,
    val group: String,
    val adjust: Adjust,
    val shadowTint: FloatArray = floatArrayOf(0f, 0f, 0f),
    val highlightTint: FloatArray = floatArrayOf(0f, 0f, 0f),
)

private fun rgb(r: Float, g: Float, b: Float) = floatArrayOf(r, g, b)

object Filters {
    val none = FilterDef("none", "Без фильтра", "", Adjust())
    val all = listOf(
        none,
        FilterDef("dawn", "Рассвет", "Свет", Adjust(exposure = .06f, contrast = -.06f, temperature = .28f, saturation = .06f, fade = .12f), rgb(.03f, 0f, .05f), rgb(.07f, .03f, -.03f)),
        FilterDef("honey", "Мёд", "Свет", Adjust(temperature = .42f, saturation = .1f, contrast = .06f, highlights = -.12f), rgb(.03f, .01f, -.02f), rgb(.06f, .04f, -.06f)),
        FilterDef("milk", "Молоко", "Свет", Adjust(exposure = .14f, contrast = -.18f, saturation = -.14f, fade = .22f, highlights = -.1f), rgb(.02f, .02f, .03f), rgb(.02f, .02f, .01f)),
        FilterDef("clear", "Ясность", "Свет", Adjust(exposure = .05f, contrast = .14f, saturation = .16f, sharpen = .3f, shadows = .12f)),
        FilterDef("tealorange", "Блокбастер", "Кино", Adjust(contrast = .18f, saturation = .08f, shadows = -.05f), rgb(-.05f, .02f, .07f), rgb(.09f, .03f, -.06f)),
        FilterDef("noir", "Нуар", "Кино", Adjust(contrast = .34f, saturation = -1f, shadows = -.14f, grain = .25f, vignette = .4f)),
        FilterDef("neonnight", "Неон", "Кино", Adjust(contrast = .2f, saturation = .25f, temperature = -.2f), rgb(.05f, -.04f, .13f), rgb(.05f, -.02f, .06f)),
        FilterDef("forest", "Лес", "Кино", Adjust(contrast = .08f, saturation = -.12f, temperature = -.06f, tint = -.14f, fade = .08f), rgb(-.03f, .04f, .01f), rgb(.03f, .04f, -.03f)),
        FilterDef("dune", "Дюна", "Кино", Adjust(contrast = .06f, saturation = -.28f, temperature = .36f, fade = .1f), rgb(.05f, .02f, -.02f), rgb(.06f, .03f, -.05f)),
        FilterDef("frost", "Иней", "Кино", Adjust(exposure = .05f, contrast = .06f, saturation = -.22f, temperature = -.36f), rgb(-.02f, .01f, .06f), rgb(-.02f, .01f, .04f)),
        FilterDef("film400", "Плёнка 400", "Плёнка", Adjust(contrast = .08f, saturation = -.04f, fade = .16f, grain = .28f, temperature = .1f), rgb(.0f, .03f, .03f), rgb(.05f, .03f, -.01f)),
        FilterDef("polar", "Полароид", "Плёнка", Adjust(exposure = .06f, contrast = -.08f, saturation = -.1f, fade = .26f, vignette = .18f), rgb(.02f, .03f, .07f), rgb(.06f, .04f, -.04f)),
        FilterDef("kodachrome", "Слайд", "Плёнка", Adjust(contrast = .24f, saturation = .2f, temperature = .12f, grain = .1f), rgb(.02f, -.01f, -.02f), rgb(.04f, .02f, -.03f)),
        FilterDef("vhs90", "Кассета", "Плёнка", Adjust(contrast = -.04f, saturation = .12f, fade = .2f, grain = .3f, tint = .1f), rgb(.05f, 0f, .06f), rgb(.0f, .04f, .02f)),
        FilterDef("bw", "Ч/Б", "Моно", Adjust(saturation = -1f, contrast = .12f)),
        FilterDef("silver", "Серебро", "Моно", Adjust(saturation = -1f, contrast = -.06f, fade = .2f, exposure = .08f), rgb(.0f, .01f, .03f), rgb(0f, 0f, .01f)),
        FilterDef("sepia", "Сепия", "Моно", Adjust(saturation = -1f, contrast = .06f, fade = .1f), rgb(.06f, .02f, -.04f), rgb(.08f, .04f, -.08f)),
        FilterDef("indigo", "Индиго", "Моно", Adjust(saturation = -1f, contrast = .16f), rgb(.02f, .01f, .16f), rgb(.04f, .03f, .08f)),
    )
    val groups = all.drop(1).map { it.group }.distinct()
    private val map = all.associateBy { it.id }
    fun get(id: String) = map[id] ?: none
}

class AdjustParam(val name: String, val icon: String, val bipolar: Boolean, val get: (Adjust) -> Float, val set: (Adjust, Float) -> Adjust)

val adjustParams = listOf(
    AdjustParam("Экспозиция", "sun", true, { it.exposure }, { a, v -> a.copy(exposure = v) }),
    AdjustParam("Контраст", "contrast", true, { it.contrast }, { a, v -> a.copy(contrast = v) }),
    AdjustParam("Насыщенность", "droplet", true, { it.saturation }, { a, v -> a.copy(saturation = v) }),
    AdjustParam("Температура", "thermo", true, { it.temperature }, { a, v -> a.copy(temperature = v) }),
    AdjustParam("Оттенок", "palette", true, { it.tint }, { a, v -> a.copy(tint = v) }),
    AdjustParam("Света", "highlights", true, { it.highlights }, { a, v -> a.copy(highlights = v) }),
    AdjustParam("Тени", "moon", true, { it.shadows }, { a, v -> a.copy(shadows = v) }),
    AdjustParam("Матовость", "cloud", false, { it.fade }, { a, v -> a.copy(fade = v) }),
    AdjustParam("Резкость", "triangle", false, { it.sharpen }, { a, v -> a.copy(sharpen = v) }),
    AdjustParam("Виньетка", "vignette", false, { it.vignette }, { a, v -> a.copy(vignette = v) }),
    AdjustParam("Зерно", "grain", false, { it.grain }, { a, v -> a.copy(grain = v) }),
)

class Named(val id: String, val name: String)

object Transitions {
    val all = listOf(
        Named("none", "Нет"), Named("fade", "Растворение"), Named("black", "Затемнение"), Named("white", "Вспышка"),
        Named("slideL", "Сдвиг влево"), Named("slideU", "Сдвиг вверх"), Named("push", "Толчок"), Named("zoom", "Наезд"),
        Named("wipe", "Шторка"), Named("circle", "Круг"), Named("blur", "Размытие"), Named("spin", "Вращение"),
        Named("glitch", "Глитч"), Named("prism", "Призма"), Named("blinds", "Жалюзи"), Named("pixel", "Пиксели"),
        Named("whip", "Хлыст"), Named("whipU", "Хлыст вверх"), Named("punch", "Удар"), Named("shake", "Тряска"), Named("warp", "Воронка"),
        Named("stretch", "Растяг"), Named("stretchU", "Растяг вверх"), Named("streak", "Полосы"), Named("fog", "Туман"), Named("focus", "Фокус"), Named("fall", "Провал"),
        Named("box", "Окно"), Named("shutter", "Створки"), Named("fan", "Веер"), Named("clock", "Часы"), Named("hex", "Соты"), Named("tear", "Разрыв"), Named("ripple", "Рябь"), Named("blocks", "Блоки"),
    )
}

object Effects {
    val groups = listOf(
        "Бит" to listOf("bump", "bshake", "bstreak", "bstretch", "bfog", "bdim", "bspin", "brgb", "bripple", "binv", "flash", "pulse"),
        "Движение" to listOf("mblur", "echo", "cam", "shake", "mtile", "droste"),
        "Растяг" to listOf("pstretch", "pstretchv", "pull", "jelly", "streak"),
        "Свет" to listOf("halo", "glow", "flare", "snow", "leak", "soft", "strobe"),
        "Глитч" to listOf("glitch", "blocks", "rgb", "prism", "vhs", "crt"),
        "Рисунок" to listOf("manga", "ink", "edge", "halftone", "poster", "invert", "duo", "hue"),
        "Размытие" to listOf("radial", "spinblur", "dirblur", "blur"),
        "Искажение" to listOf("fisheye", "swirl", "wave", "mirror", "kaleido", "tile", "pixel"),
        "Плёнка" to listOf("film", "bars", "vig"),
    )
    /** Эти эффекты сами попадают в биты музыки. */
    val onBeat = groups[0].second.toSet()
    val all = listOf(
        Named("bump", "Бит-удар"), Named("bshake", "Бит-тряска"), Named("flash", "Бит-вспышка"), Named("glow", "Сияние"), Named("cam", "Камера"),
        Named("bstreak", "Бит-полосы"), Named("bstretch", "Бит-растяг"), Named("bfog", "Бит-туман"), Named("bdim", "Бит-угасание"), Named("bspin", "Бит-вихрь"),
        Named("brgb", "Бит-RGB"), Named("bripple", "Бит-волна"), Named("binv", "Бит-негатив"),
        Named("mblur", "Motion blur"), Named("echo", "Шлейф"), Named("mtile", "Живая плитка"), Named("droste", "Окно в окне"),
        Named("pstretch", "Растяг вбок"), Named("pstretchv", "Растяг вверх"), Named("pull", "Тянучка"), Named("jelly", "Желе"), Named("streak", "Полосы"),
        Named("halo", "Белый контур"), Named("flare", "Блик"), Named("snow", "Частицы"), Named("blocks", "Блоки"), Named("manga", "Манга"), Named("ink", "Чернила"), Named("hue", "Радуга"),
        Named("radial", "Радиальное"), Named("spinblur", "Вихрь"), Named("dirblur", "Вбок"), Named("fisheye", "Рыбий глаз"), Named("swirl", "Закрутка"),
        Named("wave", "Волны"), Named("tile", "Плитка"), Named("bars", "Полосы кино"), Named("vig", "Виньетка"), Named("edge", "Неон-контур"),
        Named("invert", "Негатив"), Named("poster", "Постер"), Named("halftone", "Полутон"),
        Named("prism", "Призма"), Named("glitch", "Глитч"), Named("vhs", "VHS"), Named("rgb", "RGB-сдвиг"),
        Named("shake", "Тряска"), Named("pulse", "Пульс"), Named("leak", "Засветка"), Named("film", "Старая плёнка"),
        Named("crt", "Кинескоп"), Named("soft", "Мягкий фокус"), Named("blur", "Размытие"), Named("pixel", "Пиксели"),
        Named("mirror", "Зеркало"), Named("kaleido", "Калейдоскоп"), Named("strobe", "Стробоскоп"), Named("duo", "Дуотон"),
    )
    fun name(id: String?) = all.firstOrNull { it.id == id }?.name ?: "Эффект"
}

object Anims {
    val inOut = listOf(
        Named("none", "Нет"), Named("fade", "Проявление"), Named("up", "Снизу"), Named("down", "Сверху"),
        Named("left", "Слева"), Named("right", "Справа"), Named("pop", "Хлопок"), Named("zoom", "Наезд"),
        Named("spin", "Поворот"), Named("type", "Печать"), Named("wipe", "Шторка"),
    )
    val loop = listOf(
        Named("none", "Нет"), Named("pulse", "Пульс"), Named("float", "Парение"), Named("swing", "Качание"),
        Named("jitter", "Дрожь"), Named("blink", "Мигание"), Named("spin", "Вращение"),
    )
}

class FontDef(val id: String, val name: String, val res: Int, val weight: Int = 400)

object Fonts {
    val all = listOf(
        FontDef("onest", "Onest", R.font.onest, 600),
        FontDef("onestbold", "Onest Black", R.font.onest, 900),
        FontDef("unbounded", "Unbounded", R.font.unbounded, 700),
        FontDef("oswald", "Oswald", R.font.oswald, 600),
        FontDef("playfair", "Playfair", R.font.playfair, 600),
        FontDef("caveat", "Caveat", R.font.caveat, 700),
        FontDef("russo", "Russo One", R.font.russo),
        FontDef("rubikmono", "Rubik Mono", R.font.rubikmono),
        FontDef("pressstart", "Press Start", R.font.pressstart),
    )
    fun get(id: String) = all.firstOrNull { it.id == id } ?: all[0]
}

class TextPreset(val name: String, val spec: TextSpec)

val textPresets = listOf(
    TextPreset("Чистый", TextSpec()),
    TextPreset("Обводка", TextSpec(font = "onestbold", strokeWidth = .5f)),
    TextPreset("Плашка", TextSpec(font = "onest", color = 0xFF0B0C0E, bgColor = 0xFFF6F2EA)),
    TextPreset("Титр", TextSpec(font = "onest", size = 60f, bgColor = 0xB3000000, bgRadius = .2f)),
    TextPreset("Кино", TextSpec(font = "playfair", letterSpacing = .06f, shadow = .4f)),
    TextPreset("Плакат", TextSpec(font = "unbounded", uppercase = true, size = 96f, lineHeight = .9f)),
    TextPreset("Неон", TextSpec(font = "caveat", size = 120f, color = 0xFFFFF4F0, glow = true, shadow = .9f, shadowColor = 0xFFFF4D6D)),
    TextPreset("Удар", TextSpec(font = "russo", color = 0xFFFFC257, strokeWidth = .55f, size = 100f, uppercase = true)),
    TextPreset("Стикер", TextSpec(font = "onestbold", color = 0xFFFF7A59, strokeColor = 0xFFFFFFFF, strokeWidth = .9f, shadow = .4f)),
    TextPreset("Заметка", TextSpec(font = "caveat", size = 96f, color = 0xFF26241F, bgColor = 0xFFFFE27A, bgRadius = .08f)),
    TextPreset("Пиксель", TextSpec(font = "pressstart", size = 56f, color = 0xFF3FCFB4, shadow = 1f, shadowColor = 0xFF12443B)),
    TextPreset("Афиша", TextSpec(font = "oswald", uppercase = true, letterSpacing = .12f, size = 90f)),
)

val paletteColors = listOf(
    0xFFFFFFFF, 0xFFF6F2EA, 0xFF9A9EA5, 0xFF3A3F45, 0xFF000000, 0xFFFF4D4D, 0xFFFF7A59, 0xFFFFA04D, 0xFFFFC257, 0xFFFFE27A,
    0xFFC6E86B, 0xFF63D471, 0xFF3FCFB4, 0xFF4CC9F0, 0xFF6C9EFF, 0xFF5B5BD6, 0xFFB48CFF, 0xFFE86BD9, 0xFFFF6B9A, 0xFF8C5A3C,
)

val shapeIds = listOf("circle", "ring", "square", "round", "frame", "triangle", "star", "burst", "hex", "diamond", "spark", "line")
