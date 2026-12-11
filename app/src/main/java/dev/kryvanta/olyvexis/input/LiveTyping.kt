package dev.kryvanta.olyvexis.input

/**
 * Live typing through the phone's IME into the desktop. Each change of a hidden text field is diffed against the
 * previous text and sent as Backspaces plus new text, so composing IMEs work: Gboard's VNI/Telex turns "a" into "á"
 * by replacing it, which arrives here as one Backspace and "á".
 */
object LiveTyping {
    /** Kept in the field so Backspace on an otherwise empty field still reaches us as a change. */
    const val SENTINEL = " "

    /**
     * Sends the edit from [old] to [new]: [onDelete] once per removed character, then the added text split on new
     * lines with [onEnter] between parts. Returns the text the field should hold next: [SENTINEL] again once the IME
     * has no word in progress, or [new] unchanged while it is still composing (resetting mid-word loses the accent).
     */
    fun edit(
        old: String,
        new: String,
        composing: Boolean,
        onDelete: () -> Unit,
        onText: (String) -> Unit,
        onEnter: () -> Unit,
    ): String {
        val keep = old.commonPrefixWith(new).length
        repeat(old.length - keep) { onDelete() }
        new.substring(keep).split('\n').forEachIndexed { i, part ->
            if (i > 0) onEnter()
            if (part.isNotEmpty()) onText(part)
        }
        return if (composing && new.startsWith(SENTINEL) && '\n' !in new) new else SENTINEL
    }
}
