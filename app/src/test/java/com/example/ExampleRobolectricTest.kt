package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Expected non-blank app_name", appName.isNotBlank())
  }

  @Test
  fun `notification tap intent contains symbol extra and charts tab`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val pendingIntent = com.example.core.SignalNotificationHelper.buildTapIntent(context, "EURUSD", 101)
    val shadow = org.robolectric.Shadows.shadowOf(pendingIntent)
    val intent = shadow.savedIntent
    org.junit.Assert.assertEquals("EURUSD", intent.getStringExtra(com.example.core.SignalNotificationHelper.EXTRA_NAV_SYMBOL))
    org.junit.Assert.assertEquals("CHARTS", intent.getStringExtra(com.example.core.SignalNotificationHelper.EXTRA_NAV_TAB))
  }
}
