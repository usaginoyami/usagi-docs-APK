package com.usaginoyami.docs

/** EPUB: um zip com capítulos em XHTML, na ordem do "spine" do arquivo .opf. Só texto e imagens. */
internal object Epub {

    fun extract(bytes: ByteArray, sink: ImageSink?): String {
        val files = try {
            DocParsers.zipEntries(bytes) { name ->
                val n = name.lowercase()
                n.endsWith(".xhtml") || n.endsWith(".html") || n.endsWith(".htm") || n.endsWith(".opf") ||
                    n == "meta-inf/container.xml" || (sink != null && DocParsers.isImageName(n))
            }
        } catch (e: Exception) {
            emptyMap()
        }
        if (files.isEmpty()) throw DocException("Este arquivo não parece um .epub válido.")

        val opfPath = findOpf(files) ?: throw DocException("Este .epub não tem a lista de capítulos (arquivo .opf).")
        val opfDir = opfPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val opf = String(files.getValue(opfPath), Charsets.UTF_8)

        val manifest = HashMap<String, String>() // id → href
        val spine = ArrayList<String>() // ids em ordem
        var title = ""
        var inTitle = false
        DocParsers.scan(opf, lower = false, onTag = { t ->
            when (t.name) {
                "item" -> if (!t.closing) {
                    val id = t.attr("id")
                    val href = t.attr("href")
                    if (id != null && href != null) manifest[id] = href
                }
                "itemref" -> if (!t.closing && t.attr("linear") != "no") t.attr("idref")?.let { spine += it }
                "dc:title" -> inTitle = !t.closing && !t.selfClosing
            }
        }, onText = { s -> if (inTitle && title.isEmpty()) title = DocParsers.decodeEntities(s).trim() })

        val out = StringBuilder()
        if (title.isNotEmpty()) out.append(HEADING_MARK).append(title).append("\n\n")
        var chapters = 0
        for (id in spine) {
            val href = manifest[id] ?: continue
            val path = DocParsers.resolvePath(opfDir, href)
            val data = files[path] ?: continue
            val chapterDir = path.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
            val text = DocParsers.html(DocParsers.decodeText(data)) { src ->
                if (sink == null || src.startsWith("data:") || src.contains("://")) {
                    null
                } else {
                    files[DocParsers.resolvePath(chapterDir, src)]?.let { sink.add(it) }
                }
            }
            if (text.isBlank()) continue
            out.append(text.trim('\n')).append("\n\n")
            chapters++
        }
        if (chapters == 0) throw DocException("Não encontrei texto neste .epub.")
        return out.toString()
    }

    private fun findOpf(files: Map<String, ByteArray>): String? {
        files["META-INF/container.xml"]?.let { c ->
            var full: String? = null
            DocParsers.scan(String(c, Charsets.UTF_8), lower = false, onTag = { t ->
                if (t.name == "rootfile" && full == null) full = t.attr("full-path")
            }, onText = {})
            if (full != null && files.containsKey(full)) return full
        }
        return files.keys.firstOrNull { it.lowercase().endsWith(".opf") }
    }
}
