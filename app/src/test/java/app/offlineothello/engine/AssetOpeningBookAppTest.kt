package app.offlineothello.engine

import androidx.test.core.app.ApplicationProvider
import app.offlineothello.game.Position
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The book as the app builds it, from its packaged asset. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AssetOpeningBookAppTest {

    @Test
    fun theAppReadsTheBookFromItsAsset() {
        val book = AssetOpeningBook.fromAssets(ApplicationProvider.getApplicationContext())
        val moves = book.moves(Position.START)
        assertEquals(setOf(19, 26, 37, 44), moves?.map { it.square }?.toSet())
    }
}
