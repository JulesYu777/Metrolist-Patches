package com.metrolist.desktop.state.playback

import androidx.sqlite.SQLiteException
import java.io.IOException
import java.sql.SQLException

internal fun Exception.isHistoryStorageFailure(): Boolean =
    this is IOException || this is SQLException || this is SQLiteException
