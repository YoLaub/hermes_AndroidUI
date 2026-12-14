package com.example.hermes.tdah.now

import com.example.hermes.tdah.Toast

/** The toast after the person's own action on Now or Vue d’ensemble (mock-up "Maintenant"). */
object NowToasts {
    /** Mock-up "Maintenant": once undone, the toast goes; a refused undo stays, with OK, until read. */
    fun afterUndo(failure: String?): Toast? = failure?.let { Toast(it) }
}
