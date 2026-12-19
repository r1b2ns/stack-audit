package io.github.r1b2ns.stackaudit.ui

internal expect fun shareFile(
    name: String,
    mimeType: String,
    content: String,
)

internal expect fun shareText(text: String)
