package dev.knok.webtalk

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * [ReadabilityService] の bind ＋ 状態 API の検証（T7 画面側 / PR A）。
 *
 * onBind が [PlayerController] を返すこと・onServiceConnected が発火すること・初期状態（IDLE）・
 * addListener の状態同期を確認する。PR A では onBind が null を返しており onServiceConnected が
 * 発火しなかった — 本テストはその回帰キャッチャー。
 *
 * binder 操作は mainHandler 経由で非同期になるため、addListener のコールバックはラッチで待つ。
 * play/pause/setSpeed は PR B（UI）での実測に委ねる。
 */
@RunWith(AndroidJUnit4::class)
class ReadabilityServiceBindTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun binderExposesControllerWithIdleState() {
        val connected = CountDownLatch(1)
        var controller: PlayerController? = null
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                controller = service as? PlayerController
                connected.countDown()
            }

            override fun onServiceDisconnected(name: ComponentName?) {}
        }
        val intent = Intent(context, ReadabilityService::class.java)
        assertTrue(
            "bindService を開始できなかった",
            context.bindService(intent, connection, Context.BIND_AUTO_CREATE),
        )
        try {
            // 初回 bind はコールドスタート＋onCreate（TTS 初期化等）で時間がかかる
            assertTrue(
                "onServiceConnected がタイムアウトした（onBind が null を返していないか確認）",
                connected.await(15, TimeUnit.SECONDS),
            )
            val c = controller
            assertNotNull("binder が PlayerController でなかった", c)
            c!!
            assertEquals(PlayerUiState.IDLE, c.getState().uiState)

            // addListener は mainHandler 経由で非同期 — コールバックをラッチで待つ
            val stateChanged = CountDownLatch(1)
            var received: PlayerState? = null
            c.addListener { state ->
                received = state
                stateChanged.countDown()
            }
            assertTrue("addListener のコールバックが発火しなかった", stateChanged.await(5, TimeUnit.SECONDS))
            assertEquals(PlayerUiState.IDLE, received!!.uiState)
        } finally {
            context.unbindService(connection)
        }
    }
}