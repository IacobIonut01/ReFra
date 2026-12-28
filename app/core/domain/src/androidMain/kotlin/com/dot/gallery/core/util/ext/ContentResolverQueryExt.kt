/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.core.util.ext

import android.content.ContentResolver
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.OperationCanceledException
import com.dot.gallery.core.logging.printError
import com.dot.gallery.core.logging.printWarn
import com.dot.gallery.core.metrics.StartupTracer
import com.dot.gallery.core.util.ChangeCoalescer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val REQUERY_QUIET_MILLIS = 300L
private const val REQUERY_MAX_WAIT_MILLIS = 2_000L

/**
 * Batches MediaStore change signals: [ChangeCoalescer.request] runs the cancel
 * swap + requery + trySend after a quiet window; [ChangeCoalescer.requestNow]
 * (in-app edits via [MediaStoreRequery]) runs it immediately.
 */
private fun ProducerScope<Cursor?>.coalescedRequery(
    resolver: ContentResolver,
    uri: Uri,
    projection: Array<String>?,
    queryArgs: Bundle?,
    mutex: Mutex,
    cancellationSignal: () -> CancellationSignal,
    replaceSignal: (CancellationSignal) -> Unit
) = ChangeCoalescer(this, REQUERY_QUIET_MILLIS, REQUERY_MAX_WAIT_MILLIS, Dispatchers.IO) {
    mutex.withLock {
        cancellationSignal().cancel()
        replaceSignal(CancellationSignal())
    }
    runCatching {
        trySend(resolver.query(uri, projection, queryArgs, cancellationSignal()))
    }.onFailure { t ->
        if (t !is CancellationException && t !is OperationCanceledException) {
            printWarn("db.mediastore", "MediaStore requery failed: ${t.javaClass.simpleName}")
        }
    }
}

private fun logInitialQueryFailure(uri: Uri, t: Throwable) {
    if (t !is CancellationException && t !is OperationCanceledException) {
        printError("db.mediastore", "MediaStore query failed", throwable = t, ctx = mapOf("uri" to uri.toString()))
    }
}

fun ContentResolver.querySteppedFlow(
    uri: Uri,
    projection: Array<String>? = null,
    queryArgs: Bundle? = Bundle(),
) = callbackFlow {
    // Each query will have its own cancellationSignal.
    // Before running any new query the old cancellationSignal must be cancelled
    // to ensure the currently running query gets interrupted so that we don't
    // send data across the channel if we know we received a newer set of data.
    var cancellationSignal = CancellationSignal()
    // ContentObserver.onChange can be called concurrently so make sure
    // access to the cancellationSignal is synchronized.
    val mutex = Mutex()
    val modifiedArgs = queryArgs?.deepCopy()?.apply {
        putString(ContentResolver.QUERY_ARG_SQL_LIMIT, "250")
    }

    val requery = coalescedRequery(
        this@querySteppedFlow, uri, projection, queryArgs, mutex,
        cancellationSignal = { cancellationSignal },
        replaceSignal = { cancellationSignal = it }
    )

    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            requery.request()
        }
    }

    registerContentObserver(uri, true, observer)
    launch { MediaStoreRequery.requested.collect { requery.requestNow() } }

    // The first set of values must always be generated and cannot (shouldn't) be cancelled.
    launch(Dispatchers.IO) {
        runCatching {
            val batchSpan = StartupTracer.begin("MediaStore.queryBatch(LIMIT=250)")
            val batchCursor = query(uri, projection, modifiedArgs, null)
            val batchCount = batchCursor?.count ?: 0
            StartupTracer.end(batchSpan)
            StartupTracer.begin("MediaStore.batchResult($batchCount rows)").also { s -> StartupTracer.end(s) }
            trySend(batchCursor)
            // Only run the full query if the batch was actually limited
            if (batchCount >= 250) {
                val fullSpan = StartupTracer.begin("MediaStore.queryFull(no limit)")
                val fullCursor = query(uri, projection, queryArgs, null)
                StartupTracer.end(fullSpan)
                StartupTracer.begin("MediaStore.fullResult(${fullCursor?.count ?: 0} rows)").also { s -> StartupTracer.end(s) }
                trySend(fullCursor)
            }
        }.onFailure { logInitialQueryFailure(uri, it) }
    }

    awaitClose {
        // Stop receiving content changes.
        unregisterContentObserver(observer)
        // Cancel any possibly running query.
        cancellationSignal.cancel()
    }
}.conflate()

fun ContentResolver.queryFlow(
    uri: Uri,
    projection: Array<String>? = null,
    queryArgs: Bundle? = Bundle(),
) = callbackFlow {
    // Each query will have its own cancellationSignal.
    // Before running any new query the old cancellationSignal must be cancelled
    // to ensure the currently running query gets interrupted so that we don't
    // send data across the channel if we know we received a newer set of data.
    var cancellationSignal = CancellationSignal()
    // ContentObserver.onChange can be called concurrently so make sure
    // access to the cancellationSignal is synchronized.
    val mutex = Mutex()

    val requery = coalescedRequery(
        this@queryFlow, uri, projection, queryArgs, mutex,
        cancellationSignal = { cancellationSignal },
        replaceSignal = { cancellationSignal = it }
    )

    val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            requery.request()
        }
    }

    registerContentObserver(uri, true, observer)
    launch { MediaStoreRequery.requested.collect { requery.requestNow() } }

    // The first set of values must always be generated and cannot (shouldn't) be cancelled.
    launch(Dispatchers.IO) {
        runCatching {
            trySend(
                query(uri, projection, queryArgs, null)
            )
        }.onFailure { logInitialQueryFailure(uri, it) }
    }

    awaitClose {
        // Stop receiving content changes.
        unregisterContentObserver(observer)
        // Cancel any possibly running query.
        cancellationSignal.cancel()
    }
}.conflate()

