package dev.mobilix.launcher

/** Вырезает из лога токены и личные данные: Issues на GitHub видны всем. */
internal fun redactLog(text: String, nick: String): String {
    var s = text
    s = s.replace(Regex("eyJ[\\w-]+\\.[\\w-]+\\.[\\w-]+"), "<token>")
    s = s.replace(Regex("(?i)(--(?:accessToken|session|uuid|xuid|clientId|username)[ =,]+)[^\\s,\\]]+"), "$1<hidden>")
    s = s.replace(Regex("(?i)((?:access_?token|refresh_?token|clientToken|password)[\"']?\\s*[:=]\\s*[\"']?)[^\\s\"',}]+"), "$1<hidden>")
    s = s.replace(Regex("(Session ID is )\\S+"), "$1<hidden>")
    s = s.replace(Regex("(Setting user: )\\S+"), "$1<nick>")
    s = s.replace(Regex("[\\w.+-]+@[\\w-]+\\.[A-Za-z]{2,}"), "<email>")
    s = s.replace(Regex("(Connecting to )[^,\\s]+"), "$1<server>")
    s = s.replace(Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b"), "<ip>")
    if (nick.length >= 3) s = s.replace(nick, "<nick>")
    return s
}
