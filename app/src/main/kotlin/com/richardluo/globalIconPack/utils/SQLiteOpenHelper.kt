package com.richardluo.globalIconPack.utils

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteDatabase.OpenParams
import android.database.sqlite.SQLiteException
import android.util.Log
import androidx.core.database.sqlite.transaction
import java.io.File

/*
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

/* A fork of SQLiteOpenHelper to bypass permission issue. Rewrite in kotlin. 2025/4/14 */

/** App-side helper: Android's normal open path would reset permissions on a shared file. */
abstract class SQLiteOpenHelper(
  private val context: Context,
  name: String,
  private val targetVersion: Int,
  builder: OpenParams.Builder,
) : AutoCloseable {
  @Volatile var databaseName: String = name
    private set
  private val params = builder.addOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY).build()
  private var database: SQLiteDatabase? = null
  private var initializing = false

  init {
    require(targetVersion >= 1)
  }

  private fun databaseFile() = databaseName.let {
    if (it.startsWith(File.separatorChar)) File(it) else context.getDatabasePath(it)
  }

  protected fun writable() = databaseFile().let { !it.exists() || (it.canRead() && it.canWrite()) }

  @Synchronized
  internal fun migrate(name: String, block: (File) -> Unit) {
    check(!initializing) { "Migration during database initialization or migration" }
    check(database?.let { it.isOpen && it.inTransaction() } != true) { "Migration during transaction" }
    initializing = true
    try {
      val source = databaseFile()
      database?.takeIf { it.isOpen }?.close()
      database = null
      block(source)
      databaseName = name
    } finally {
      initializing = false
    }
  }

  val writableDatabase: SQLiteDatabase get() = open(writable = true)
  val readableDatabase: SQLiteDatabase get() = open(writable = false)

  @Synchronized
  private fun open(writable: Boolean): SQLiteDatabase {
    check(!initializing) { "getDatabase called recursively" }
    val previous = database?.takeIf { it.isOpen }
    if (previous != null && (!writable || !previous.isReadOnly)) return previous
    initializing = true
    var db: SQLiteDatabase? = null
    try {
      val file = databaseFile()
      db = try {
        SQLiteDatabase.openDatabase(file, params)
      } catch (error: SQLException) {
        if (writable) throw error
        Log.e("SQLiteOpenHelper", "Cannot open for writing, trying read-only", error)
        val readOnly = OpenParams.Builder(params)
          .removeOpenFlags(SQLiteDatabase.CREATE_IF_NECESSARY)
          .addOpenFlags(SQLiteDatabase.OPEN_READONLY)
          .build()
        SQLiteDatabase.openDatabase(file, readOnly)
      }
      if (db.version != targetVersion) {
        if (db.isReadOnly) throw SQLiteException("Cannot migrate read-only database")
        db.transaction {
          // Another process may have completed the upgrade before this transaction began.
          val current = version
          if (current != targetVersion) {
            when {
              current == 0 -> onCreate(this)
              current > targetVersion -> throw SQLiteException("Cannot downgrade $current to $targetVersion")
              else -> onUpgrade(this, current, targetVersion)
            }
            version = targetVersion
          }
        }
      }
      previous?.close()
      database = db
      return db
    } finally {
      initializing = false
      if (db !== database) db?.close()
    }
  }

  @Synchronized
  override fun close() {
    check(!initializing) { "Closed during initialization" }
    database?.takeIf { it.isOpen }?.close()
    database = null
  }

  abstract fun onCreate(db: SQLiteDatabase)
  abstract fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int)
}
