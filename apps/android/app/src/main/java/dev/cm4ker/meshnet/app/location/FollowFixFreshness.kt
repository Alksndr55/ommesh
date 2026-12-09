package dev.cm4ker.meshnet.app.location

internal fun isFollowFixFresh(fixMs: Long, nowMs: Long, maxAgeMs: Long): Boolean =
    fixMs > 0L && nowMs >= fixMs && nowMs - fixMs <= maxAgeMs
