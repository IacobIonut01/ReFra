/*
 * SPDX-FileCopyrightText: 2023-2026 IacobIacob01
 * SPDX-License-Identifier: Apache-2.0
 */

package com.dot.gallery.cloud

import com.dot.gallery.cloud.core.ConnectionState
import com.dot.gallery.cloud.core.MediaCapabilityProvider
import com.dot.gallery.cloud.core.ProviderCapability
import com.dot.gallery.cloud.core.ProviderRegistry
import com.dot.gallery.cloud.core.ProviderType
import com.dot.gallery.cloud.core.awaitSettledProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderRegistrySettleTest {

    private class FakeProvider : MediaCapabilityProvider {
        override val providerType = ProviderType.WEBDAV
        override val displayName = "fake"
        override val isAvailable = true
        override val capabilities = emptySet<ProviderCapability>()
    }

    @Test
    fun awaitReturnsProviderOnceAuthenticationSettlesToConnected() = runBlocking {
        val registry = ProviderRegistry()
        val provider = FakeProvider()
        val starting = launch {
            delay(20)
            registry.register(7L, provider)
            registry.updateConnectionState(7L, ConnectionState.AUTHENTICATING)
            delay(20)
            registry.updateConnectionState(7L, ConnectionState.CONNECTED)
        }

        assertSame(provider, registry.awaitSettledProvider(7L, 5_000L))
        starting.join()
    }

    @Test
    fun awaitReturnsProviderWhenConnectionEndsInError() = runBlocking {
        val registry = ProviderRegistry()
        val provider = FakeProvider()
        val starting = launch {
            delay(20)
            registry.register(7L, provider)
            registry.updateConnectionState(7L, ConnectionState.ERROR)
        }

        assertSame(provider, registry.awaitSettledProvider(7L, 5_000L))
        starting.join()
    }

    @Test
    fun awaitReturnsNullForAccountThatIsNeverRegistered() = runBlocking {
        val registry = ProviderRegistry()

        assertNull(registry.awaitSettledProvider(9L, 100L))
    }

    @Test
    fun awaitDoesNotWaitWhenProviderAlreadyConnected() = runBlocking {
        val registry = ProviderRegistry()
        val provider = FakeProvider()
        registry.register(7L, provider)
        registry.updateConnectionState(7L, ConnectionState.CONNECTED)

        val start = System.nanoTime()
        assertSame(provider, registry.awaitSettledProvider(7L, 10_000L))
        assertTrue(System.nanoTime() - start < 5_000_000_000L)
    }
}
