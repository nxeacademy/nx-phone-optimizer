package com.nx.optimizer.data

import android.content.Context
import androidx.room.Room
import com.nx.optimizer.data.local.NxDatabase

class NxRepository private constructor(context: Context) {
    val db: NxDatabase = Room.databaseBuilder(context.applicationContext, NxDatabase::class.java, "nx_optimizer.db")
        .fallbackToDestructiveMigration(true).build() // v1->v2 adds tables; local history is re-recordable, documented in QA_AUDIT.md
    companion object {
        @Volatile private var INSTANCE: NxRepository? = null
        fun get(context: Context): NxRepository = INSTANCE ?: synchronized(this) { INSTANCE ?: NxRepository(context).also { INSTANCE = it } }
    }
}
