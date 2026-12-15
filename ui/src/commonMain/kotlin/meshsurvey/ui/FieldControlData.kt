package meshsurvey.ui

// Non-tool glyphs. Resolve alongside the tool and navigation vectors in FieldIcons.vector.
internal object FieldControlData {
    val paths: Map<String, Pair<String, String>> = mapOf(
        "map-layers" to ("M 2 8 L 12 3 L 22 8 L 12 13 Z M 2 13 L 12 18 L 22 13 M 2 17 L 12 22 L 22 17" to ""),
        "map-filter" to ("M 2 4 H 22 L 14 13 V 21 L 10 19 V 13 Z" to ""),
        "map-center" to ("M 19 12 A 7 7 0 1 1 5 12 A 7 7 0 1 1 19 12 Z M 2 12 H 5 M 19 12 H 22 M 12 2 V 5 M 12 19 V 22 M 11.5 12 H 12.5" to ""),
        "map-follow" to ("M 3 10 L 21 3 L 14 21 L 11 13 Z" to ""),
        "map-hold" to ("M 5 10 H 19 Q 21 10 21 12 V 19 Q 21 21 19 21 H 5 Q 3 21 3 19 V 12 Q 3 10 5 10 Z M 7 10 V 7 A 5 5 0 0 1 17 7 V 10 M 12 15 V 17" to ""),
        "map-fit" to ("M 3 9 V 3 H 9 M 15 3 H 21 V 9 M 21 15 V 21 H 15 M 9 21 H 3 V 15 M 15 12 A 3 3 0 1 1 9 12 A 3 3 0 1 1 15 12 Z" to ""),
        "map-legend" to ("M 3 4 H 7 V 8 H 3 Z M 12 6 H 21 M 5 14 L 8 20 H 2 Z M 12 17 H 21" to ""),
        "map-north" to ("M 12 2 L 19 21 L 12 17 L 5 21 Z M 12 4 V 12" to ""),
        "workspace" to ("M 4 3 H 20 Q 22 3 22 5 V 19 Q 22 21 20 21 H 4 Q 2 21 2 19 V 5 Q 2 3 4 3 Z M 9 3 V 21 M 9 11 H 22" to ""),
        "divider" to ("M 12 3 V 21 M 7 8 L 3 12 L 7 16 M 17 8 L 21 12 L 17 16" to ""),
        "chevron" to ("M 9 5 L 16 12 L 9 19" to ""),
        "close" to ("M 5 5 L 19 19 M 19 5 L 5 19" to ""),
        "search" to ("M 18 10.5 A 7.5 7.5 0 1 1 3 10.5 A 7.5 7.5 0 1 1 18 10.5 Z M 16 16 L 22 22" to ""),
        "favorite" to ("M 12 2 L 15 8.4 L 22 9.2 L 17 14 L 18.3 21 L 12 17.6 L 5.7 21 L 7 14 L 2 9.2 L 9 8.4 Z" to ""),
        "check" to ("M 4 12 L 9 17 L 20 6" to ""),
        "warning" to ("M 12 2 L 22 21 H 2 Z M 12 9 V 13 M 12 17 V 17.2" to ""),
        "offline" to ("M 4 5 H 9 L 12 8 H 20 Q 22 8 22 10 V 18 Q 22 20 20 20 H 4 Q 2 20 2 18 V 7 Q 2 5 4 5 Z M 9 14 L 11.5 16.5 L 16 12" to ""),
        "rx" to ("M 12 3 V 15 M 7 10 L 12 15 L 17 10 M 3 15 V 20 H 21 V 15" to ""),
        "tx" to ("M 12 15 V 3 M 7 8 L 12 3 L 17 8 M 3 15 V 20 H 21 V 15" to ""),
        "missed" to ("M 22 12 A 10 10 0 1 1 2 12 A 10 10 0 1 1 22 12 Z M 8.5 8.5 L 15.5 15.5 M 15.5 8.5 L 8.5 15.5" to ""),
        "idle" to ("M 22 12 A 10 10 0 1 1 2 12 A 10 10 0 1 1 22 12 Z M 8 12 H 16" to ""),
        "stop" to ("M 5 4 H 19 Q 20 4 20 5 V 19 Q 20 20 19 20 H 5 Q 4 20 4 19 V 5 Q 4 4 5 4 Z" to ""),
        "zoom-in" to ("M 3 12 H 21 M 12 3 V 21" to ""),
        "zoom-out" to ("M 3 12 H 12 H 21" to ""),
    )
}
