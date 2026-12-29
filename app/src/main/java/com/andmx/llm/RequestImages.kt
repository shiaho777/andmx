package com.andmx.llm

internal object RequestImages {
    const val SCREEN_MESSAGE = "以下是刚才工具返回的屏幕截图，请直接看画面。坐标按截图像素。不要到 shell 里找 png，guest 里没有 adb、screencap、input。"

    fun project(request: ChatRequest, reduced: Boolean = false): ChatRequest {
        val messages = request.messages
        if (messages.none { !it.imageUrls.isNullOrEmpty() }) return request
        val active = request.videoStartIndex ?: messages.indexOfLast { it.role == "user" && it.content != SCREEN_MESSAGE }
        val screenLimit = if (reduced) 1 else 4
        var bytes = if (reduced) 4L shl 20 else 12L shl 20
        var slots = if (reduced) 6 else 16
        var screens = 0
        var result: MutableList<ApiMessage>? = null
        val latest = messages.indexOfLast { !it.imageUrls.isNullOrEmpty() }
        for (priority in 0..2) {
            for (i in messages.indices.reversed()) {
                val message = messages[i]
                val images = message.imageUrls?.takeIf { it.isNotEmpty() } ?: continue
                val screen = message.role == "tool" || message.content == SCREEN_MESSAGE
                val rank = when {
                    i == latest || !screen && i == active -> 0
                    screen -> 2
                    else -> 1
                }
                if (rank != priority) continue
                val size = images.sumOf { it.length.toLong() }
                if (rank != 0 && (size > bytes || images.size > slots || screen && screens + images.size > screenLimit)) {
                    val copy = result ?: messages.toMutableList().also { result = it }
                    val hint = if (screen) "Previous tool image omitted. Request a new capture if needed."
                        else "Earlier reference image omitted. Ask for it if needed."
                    copy[i] = message.copy(content = listOfNotNull(message.content?.takeUnless { it == SCREEN_MESSAGE }, "[$hint]").joinToString("\n"), imageUrls = null)
                } else {
                    bytes -= size
                    slots -= images.size
                    if (screen) screens += images.size
                }
            }
        }
        return result?.let { request.copy(messages = it) } ?: request
    }
}
