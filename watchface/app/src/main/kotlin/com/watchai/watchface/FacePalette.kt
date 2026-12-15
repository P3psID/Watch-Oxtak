package com.watchai.watchface

import android.graphics.Color

enum class FacePalette(val background: Int, val foreground: Int) {
    ORIGINAL(Color.BLACK, Color.rgb(242, 242, 242)),
    GREEN(Color.rgb(0, 128, 0), Color.BLACK),
    RED(Color.rgb(204, 0, 0), Color.BLACK),
    BLUE(Color.rgb(21, 96, 189), Color.BLACK),
    GREY(Color.LTGRAY, Color.BLACK),
    WHITE(Color.WHITE, Color.BLACK),
}