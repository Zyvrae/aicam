package io.github.zyvrae.aicam.engine

/** What a friend can send when something is wrong with their phone. Only about the phone: no photo, no ID, nothing they said or scanned. */
fun phoneReport(
    app: String, model: String, android: String, can: DeviceCapabilities?, facts: List<String>, photo: String?, way: String?, stats: CameraStats?,
    faces: FaceFrame?, screen: String, speech: String, scan: ScanReport?, error: String?, sizes: String? = null, shapes: List<String> = emptyList(), look: Pair<Int, String>? = null, times: List<String> = emptyList(),
): String = buildList {
    add("AI Cam $app")
    add("Phone: $model, $android")
    add("Screen: $screen")
    if (can != null) {
        fun yes(name: String, has: Boolean) = name.takeIf { has }
        add("Zoom: ${can.lenses.joinToString { "%.1fx".format(java.util.Locale.ROOT, it) }}, from %.1fx to %.1fx".format(java.util.Locale.ROOT, can.minZoom, can.maxZoom))
        val has = listOfNotNull(
            yes("front camera", can.hasFront), yes("back camera", can.hasBack), yes("light", can.hasFlash), yes("portrait", can.portrait), yes("night", can.night), yes("brighter live view", can.nightBoost),
            yes("steady photo", can.steadyPhoto), yes("steady video", can.steadyVideo), yes("gyroscope", can.gyroscope), yes("face focus", can.faceFocus),
            yes("ISO", can.manual.iso != null), yes("shutter speed", can.manual.shutterNs != null), yes("focus by hand", can.manual.nearestFocus != null), yes("white balance", can.manual.whiteBalance),
        )
        add("Has: ${has.joinToString()}")
        add("Exposure: ${can.manual.exposureSteps} steps each way. Video: up to ${can.frameRates.max()} a second")
    }
    if (photo != null) add("Photo: $photo${way?.let { ". $it" }.orEmpty()}")
    if (sizes != null) add("Sizes: $sizes")
    if (shapes.isEmpty()) add("Shape: not measured yet") else addAll(shapes)
    if (stats != null && stats.fps > 0) add("Live view: ${stats.size}, %.0f a second, ${stats.dropped} of ${stats.frames} missed".format(java.util.Locale.ROOT, stats.fps))
    if (faces != null) add("Face finder: ${faces.ms} ms")
    if (look != null) add("Look change: ${look.first} ms, ${look.second}")
    addAll(times)
    add("Speech: $speech")
    addAll(facts)
    if (scan != null) add("Last scan: ${scan.answer}, ${scan.ms} ms${if (scan.errors.isEmpty()) "" else ", ${scan.errors}"}")
    add("Last error: ${error ?: "none"}")
}.joinToString("\n")
