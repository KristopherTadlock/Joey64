package com.joeysretro.joey64

/**
 * Shared resource ids: stable name hashes, not Android R ids and not
 * positions. Inserting a string mid-file renumbers nothing (the generated
 * tables gain one line), and the value classes make handing one to an
 * Android API that expects a real R id (stringResource, Toast.makeText,
 * Notification.setSmallIcon, Context.getString) a compile error instead of
 * a Resources.NotFoundException. Only the generated tables in :shared mint
 * ids (internal constructor); :app passes them around and unwraps through
 * ResTable at the few sinks that genuinely need the R id.
 *
 * The hash is FNV-1a over the resource name, masked positive; the
 * generator (devtools/gen-res.py) fails on a collision within a table.
 * Nothing persists these values.
 */
@JvmInline
value class StrId internal constructor(val value: Int)

@JvmInline
value class PluralId internal constructor(val value: Int)

@JvmInline
value class DrawableId internal constructor(val value: Int)

@JvmInline
value class FontId internal constructor(val value: Int)
