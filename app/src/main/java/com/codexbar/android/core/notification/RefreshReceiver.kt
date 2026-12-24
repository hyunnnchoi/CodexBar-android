package com.codexbar.android.core.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.codexbar.android.core.refresh.RefreshScheduler
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** The refresh button of the notification. */
@AndroidEntryPoint
class RefreshReceiver : BroadcastReceiver() {

    @Inject
    lateinit var scheduler: RefreshScheduler

    override fun onReceive(context: Context, intent: Intent?) = scheduler.refreshNow()
}
