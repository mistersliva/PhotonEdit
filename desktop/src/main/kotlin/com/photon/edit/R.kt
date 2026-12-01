package com.photon.edit

/** Номера шрифтов: общий каталог ссылается на них так же, как в Android. */
object R {
    object font {
        const val onest = 1
        const val unbounded = 2
        const val oswald = 3
        const val playfair = 4
        const val caveat = 5
        const val russo = 6
        const val rubikmono = 7
        const val pressstart = 8
    }

    private val names = listOf("", "onest", "unbounded", "oswald", "playfair", "caveat", "russo", "rubikmono", "pressstart")
    private val data = HashMap<Int, ByteArray>()
    @Synchronized fun fontData(id: Int): ByteArray = data.getOrPut(id) { R::class.java.getResourceAsStream("/font/${names[id]}.ttf")!!.readBytes() }
}
