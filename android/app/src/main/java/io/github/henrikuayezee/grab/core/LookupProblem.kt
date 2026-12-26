package io.github.henrikuayezee.grab.core

import android.content.Context
import io.github.henrikuayezee.grab.R
import java.io.IOException

/** A problem to show, in plain words: what happened and what to do. */
data class Problem(val text: String, val canRetry: Boolean = false)

/** What to tell the user when looking a post up threw [e]. */
fun lookupProblem(ctx: Context, e: Exception): Problem = when (e) {
    is TombstoneException -> Problem(ctx.getString(R.string.err_tombstone))
    is GoneException -> Problem(ctx.getString(R.string.err_gone))
    is HttpException -> Problem(ctx.getString(R.string.err_lookup, e.message.orEmpty()), canRetry = true)
    is IOException -> Problem(ctx.getString(R.string.err_offline, Platform.TWITTER.label), canRetry = true)
    else -> Problem(ctx.getString(R.string.err_lookup, e.message ?: e.javaClass.simpleName), canRetry = true)
}
