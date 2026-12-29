package com.ethran.notable.testing

import android.content.Context
import androidx.room.Room
import com.ethran.notable.data.personal.PersonalDatabase

internal fun createPersonalDatabaseForTest(context: Context): PersonalDatabase =
    Room.inMemoryDatabaseBuilder(context, PersonalDatabase::class.java).allowMainThreadQueries().build()
