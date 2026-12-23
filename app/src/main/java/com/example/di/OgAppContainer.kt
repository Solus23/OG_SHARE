package com.example.di

import android.app.Application
import com.example.core.engine.FileHyperResumeStore
import com.example.core.engine.HyperFlowEngine
import com.example.core.engine.HyperResumeStore
import com.example.core.online.OnlineController
import com.example.core.platform.AndroidDiscoveryAdapter
import com.example.core.security.AndroidKeystoreIdentityManager
import com.example.core.security.IdentityKeyProvider
import com.example.core.transport.EncryptedRelayClient
import com.example.core.transport.UnconfiguredEncryptedRelayClient
import com.example.data.OgRepository
import com.example.data.local.OgDatabase
import com.example.data.local.PreferencesRepository
import java.io.File

/**
 * Lightweight constructor-injection container keeping ViewModels testable and decoupled
 * from framework singletons without heavy DI code generation overhead.
 */
interface OgAppDependencies {
    val repository: OgRepository
    val preferencesRepository: PreferencesRepository
    val discoveryAdapter: AndroidDiscoveryAdapter
    val identityKeyManager: IdentityKeyProvider
    val relayClient: EncryptedRelayClient
    val hyperResumeStore: HyperResumeStore
    val hyperFlowEngine: HyperFlowEngine
    val onlineController: OnlineController
}

class DefaultOgAppContainer(application: Application) : OgAppDependencies {
    private val database: OgDatabase by lazy { OgDatabase.getInstance(application) }
    private val ogRootDir: File by lazy { File(application.filesDir, "ogshare") }

    override val repository: OgRepository by lazy {
        OgRepository(application, database.ogDao())
    }

    override val preferencesRepository: PreferencesRepository by lazy {
        PreferencesRepository(application)
    }

    override val discoveryAdapter: AndroidDiscoveryAdapter by lazy {
        AndroidDiscoveryAdapter(application)
    }

    override val identityKeyManager: IdentityKeyProvider by lazy {
        AndroidKeystoreIdentityManager()
    }

    override val relayClient: EncryptedRelayClient by lazy {
        UnconfiguredEncryptedRelayClient()
    }

    override val onlineController: OnlineController by lazy {
        OnlineController.get(application)
    }

    override val hyperResumeStore: HyperResumeStore by lazy {
        FileHyperResumeStore(File(ogRootDir, "resume"))
    }

    override val hyperFlowEngine: HyperFlowEngine by lazy {
        HyperFlowEngine(
            resumeStore = hyperResumeStore,
            chunkTempDir = File(ogRootDir, "staging"),
            outputDir = File(ogRootDir, "received")
        )
    }
}
