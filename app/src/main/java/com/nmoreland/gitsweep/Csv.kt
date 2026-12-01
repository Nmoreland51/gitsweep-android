package com.nmoreland.gitsweep

object Csv {
    fun build(items: List<ResultItem>): String = buildString {
        appendLine("type,title,repo,description,url,stars,updated,extra")
        for (i in items) {
            appendLine(
                listOf(
                    i.scope.label, i.title, i.repo.orEmpty(), i.description, i.url,
                    i.stars?.toString().orEmpty(), i.updated.orEmpty(), i.extra,
                ).joinToString(",") { escape(it) }
            )
        }
    }

    fun escape(value: String): String {
        val flat = value.replace("\r", " ").replace("\n", " ")
        return if (flat.any { it == ',' || it == '"' }) "\"" + flat.replace("\"", "\"\"") + "\"" else flat
    }
}
