package com.nx.optimizer

import android.app.Application
import com.nx.optimizer.data.NxRepository

class NXOptimizerApp : Application() {
    lateinit var repository: NxRepository
    override fun onCreate() { super.onCreate(); repository = NxRepository.get(this) }
}
