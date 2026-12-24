package com.codexbar.android.di

import android.content.Context
import com.codexbar.android.BuildConfig
import com.codexbar.android.core.data.desktop.AndroidTailnetStatus
import com.codexbar.android.core.data.desktop.DesktopClient
import com.codexbar.android.core.data.desktop.TailnetGuard
import com.codexbar.android.core.data.phone.ClaudeFetcher
import com.codexbar.android.core.data.phone.CodexFetcher
import com.codexbar.android.core.data.phone.CopilotFetcher
import com.codexbar.android.core.data.phone.DeepSeekFetcher
import com.codexbar.android.core.data.phone.ElevenLabsFetcher
import com.codexbar.android.core.data.phone.GeminiFetcher
import com.codexbar.android.core.data.phone.KimiFetcher
import com.codexbar.android.core.data.phone.MiniMaxFetcher
import com.codexbar.android.core.data.phone.MoonshotFetcher
import com.codexbar.android.core.data.phone.OllamaFetcher
import com.codexbar.android.core.data.phone.OpenCodeGoFetcher
import com.codexbar.android.core.data.phone.OpenRouterFetcher
import com.codexbar.android.core.data.phone.PoeFetcher
import com.codexbar.android.core.data.phone.SyntheticFetcher
import com.codexbar.android.core.data.phone.UsageFetcher
import com.codexbar.android.core.data.phone.VeniceFetcher
import com.codexbar.android.core.data.phone.ZaiFetcher
import com.codexbar.android.core.network.HttpJson
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.ElementsIntoSet
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.net.Proxy
import java.time.Clock
import java.time.Duration
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private fun clientBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        // A redirect could carry a key to another host. No API used here needs one.
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("User-Agent", "CodexBar-Android/${BuildConfig.VERSION_NAME}")
                    .build()
            )
        }
        .apply {
            if (BuildConfig.DEBUG) {
                // Method, URL and status only: headers and bodies hold tokens.
                addInterceptor(HttpLoggingInterceptor().setLevel(HttpLoggingInterceptor.Level.BASIC))
            }
        }

    @Provides
    @Singleton
    fun httpJson(clock: Clock): HttpJson {
        val client = clientBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .readTimeout(Duration.ofSeconds(30))
            .callTimeout(Duration.ofSeconds(45))
            // The app as a whole may speak plain HTTP (to the tailnet), services never.
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .build()
        return HttpJson(client, clock)
    }

    @Provides
    @Singleton
    fun desktopClient(@ApplicationContext context: Context): DesktopClient {
        val tailnet = AndroidTailnetStatus(context)
        val client = clientBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            // The computer answers after measuring, which it gives up on after 30 seconds.
            .readTimeout(Duration.ofSeconds(45))
            .callTimeout(Duration.ofSeconds(60))
            .proxy(Proxy.NO_PROXY)
            .addNetworkInterceptor(TailnetGuard(tailnet))
            .build()
        return DesktopClient(client, tailnet)
    }

    /** One entry per [com.codexbar.android.core.domain.model.AiService]. */
    @Provides
    @ElementsIntoSet
    fun usageFetchers(
        claude: ClaudeFetcher,
        codex: CodexFetcher,
        gemini: GeminiFetcher,
        copilot: CopilotFetcher,
        openRouter: OpenRouterFetcher,
        zai: ZaiFetcher,
        kimi: KimiFetcher,
        miniMax: MiniMaxFetcher,
        openCodeGo: OpenCodeGoFetcher,
        ollama: OllamaFetcher,
        synthetic: SyntheticFetcher,
        elevenLabs: ElevenLabsFetcher,
        deepSeek: DeepSeekFetcher,
        moonshot: MoonshotFetcher,
        poe: PoeFetcher,
        venice: VeniceFetcher
    ): Set<UsageFetcher> = setOf(
        claude, codex, gemini, copilot, openRouter, zai, kimi, miniMax,
        openCodeGo, ollama, synthetic, elevenLabs, deepSeek, moonshot, poe, venice
    )
}
