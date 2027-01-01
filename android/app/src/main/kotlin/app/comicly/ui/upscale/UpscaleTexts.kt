package app.comicly.ui.upscale

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.comicly.R
import app.comicly.core.UpscaleModel
import app.comicly.upscale.ProbeProblem
import app.comicly.upscale.Slow
import app.comicly.upscale.UpscaleStatus
import java.text.DecimalFormat
import kotlin.math.roundToInt

val UpscaleModel.displayName: String
    get() = when (this) {
        UpscaleModel.ANIME_VIDEO_V3 -> "animevideov3"
        UpscaleModel.ANIME4_K -> "Anime4K"
    }

/** "40 ms", "4.8 s". */
@Composable
fun pageTime(ms: Double): String =
    if (ms >= 1000) stringResource(R.string.upscale_seconds, DecimalFormat("0.#").format(ms / 1000))
    else stringResource(R.string.upscale_millis, ms.roundToInt())

/** The warning next to whatever turns upscaling on (decisions 28 and 29). */
@Composable
fun slowText(slow: Slow): String =
    stringResource(if (slow.noGpu) R.string.upscale_slow_no_gpu else R.string.upscale_slow, pageTime(slow.pageMs))

@Composable
private fun problemText(problem: ProbeProblem?): String = stringResource(
    when (problem) {
        ProbeProblem.NO_GPU -> R.string.upscale_problem_no_gpu
        ProbeProblem.CANT_RUN, null -> R.string.upscale_problem_cant_run
        ProbeProblem.CRASHED -> R.string.upscale_problem_crashed
        ProbeProblem.TIMED_OUT -> R.string.upscale_problem_timed_out
        ProbeProblem.WRONG_PICTURE -> R.string.upscale_problem_wrong_picture
    },
)

/** Why a model that isn't available can't run here. */
@Composable
fun unavailableText(status: UpscaleStatus, model: UpscaleModel): String {
    if (status.stopped) return stringResource(R.string.upscale_stopped)
    return when (model) {
        UpscaleModel.ANIME4_K ->
            if (status.anime4kTooSlow) stringResource(R.string.upscale_problem_too_slow) else problemText(status.probe?.anime4k?.problem)
        UpscaleModel.ANIME_VIDEO_V3 -> problemText(status.probe?.gpu?.problem ?: status.probe?.cpu?.problem)
    }
}

/** Why nothing here can upscale. */
@Composable
fun nothingRunsText(status: UpscaleStatus): String = unavailableText(
    status,
    if (status.anime4kTooSlow) UpscaleModel.ANIME4_K else UpscaleModel.ANIME_VIDEO_V3,
)
