package com.qingji.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(entities = [Tx::class], version = 1, exportSchema = false)
abstract class AppDb : RoomDatabase() {

    abstract fun txDao(): TxDao

    companion object {
        fun build(context: Context): AppDb =
            Room.databaseBuilder(context, AppDb::class.java, "jiji.db")
                .fallbackToDestructiveMigration()
                .build()
    }
}
