package com.phoneai.convo.ui

/** Strip structural edge pipes only; preserve empty cells and escaped literal pipes. */
internal fun splitMarkdownTableRow(line: String): List<String> {
    val body = line.trim().removePrefix("|")
    val cells = mutableListOf<String>()
    val cell = StringBuilder()
    var index = 0
    while (index < body.length) {
        when {
            body[index] == '\\' && index + 1 < body.length -> {
                val next = body[index + 1]
                if (next == '|' || next == '\\') cell.append(next)
                else cell.append('\\').append(next)
                index += 2
            }
            body[index] == '|' -> {
                cells.add(cell.toString().trim())
                cell.clear()
                index++
            }
            else -> cell.append(body[index++])
        }
    }
    // A final unescaped pipe closes the row; it does not add another column.
    var backslashes = 0
    var cursor = body.lastIndex - 1
    while (cursor >= 0 && body[cursor--] == '\\') backslashes++
    if (!body.endsWith('|') || backslashes % 2 == 1) cells.add(cell.toString().trim())
    return cells
}
