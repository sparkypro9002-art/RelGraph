package com.relgraph.app

import android.app.Application
import com.relgraph.app.data.db.RelGraphDatabase
import com.relgraph.app.data.repository.RelGraphRepository
import com.relgraph.app.data.storage.AvatarStorage

class RelGraphApp : Application() {
    val database: RelGraphDatabase by lazy {
        RelGraphDatabase.getInstance(this)
    }

    val avatarStorage: AvatarStorage by lazy {
        AvatarStorage(this)
    }

    val repository: RelGraphRepository by lazy {
        RelGraphRepository(
            context = this,
            db = database,
            avatarStorage = avatarStorage
        )
    }
}
