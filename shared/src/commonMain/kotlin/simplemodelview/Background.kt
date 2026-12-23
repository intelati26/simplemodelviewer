package simplemodelview

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * The pages ask the repositories from the thread that handles touches, and what follows a download runs there again. Reading a long text or decoding a grid there holds
 * the touches up, so those steps go through one of these. Only the step itself: the repositories' own caches stay on the caller's thread, where they were safe.
 */

/** Reads a downloaded text in the background. */
internal suspend fun <T> reading(block: () -> T): T = withContext(Dispatchers.Default) { block() }

private val decoders = Dispatchers.Default.limitedParallelism(2)

/** Decodes a downloaded grid in the background, two at a time at most: each needs room for a whole grid, and many at once could run the phone out of memory. */
internal suspend fun <T> decoding(block: () -> T): T = withContext(decoders) { block() }
