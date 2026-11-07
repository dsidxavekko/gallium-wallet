package app.gallium.wallet.feature.backup

import app.gallium.wallet.core.data.SeedQuiz
import app.gallium.wallet.core.screenshot.PHONE
import app.gallium.wallet.core.screenshot.captureThemes
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = PHONE)
class BackupScreenshotTest {

    private fun backup(name: String, step: BackupStep) = captureThemes("backup_$name") {
        BackupCheckScreen(step = step, onBack = {}, onStart = {}, onAnswer = {}, onTryAgain = {}, onDone = {})
    }

    @Test fun intro() = backup("intro", BackupStep.Intro)

    @Test fun question() = backup(
        "question",
        BackupStep.Question(SeedQuiz.Question(position = 6, answer = "absorb", options = listOf("able", "absorb", "abuse", "above")), 2, 3),
    )

    @Test fun passed() = backup("passed", BackupStep.Passed)

    @Test fun failed() = backup("failed", BackupStep.Failed)
}
