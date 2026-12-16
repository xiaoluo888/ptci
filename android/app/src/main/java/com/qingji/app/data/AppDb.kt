package com.qingji.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [Tx::class, MerchantTag::class], version = 2, exportSchema = false)
abstract class AppDb : RoomDatabase() {

    abstract fun txDao(): TxDao

    companion object {
        private val tagsMigration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tx ADD COLUMN assistantTags TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tx ADD COLUMN merchantTags TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE TABLE merchant_tag (merchant TEXT NOT NULL, topic TEXT NOT NULL, PRIMARY KEY(merchant, topic))")
            }
        }

        fun build(context: Context): AppDb =
            Room.databaseBuilder(context, AppDb::class.java, "jiji.db")
                .addMigrations(tagsMigration)
                .build()
    }
}
