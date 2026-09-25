package com.alex.rusmap.core.domain.error

import com.alex.rusmap.core.domain.model.DataOrigin
import kotlin.coroutines.cancellation.CancellationException

/** Result of a provider/repository call. Never throws for expected failures. */
sealed interface Outcome<out T> {
    data class Success<out T>(val value: T, val origin: DataOrigin = DataOrigin.LIVE) : Outcome<T>
    data class Failure(val error: AppError) : Outcome<Nothing>
}

inline fun <T, R> Outcome<T>.map(transform: (T) -> R): Outcome<R> = when (this) {
    is Outcome.Success -> Outcome.Success(transform(value), origin)
    is Outcome.Failure -> this
}

fun <T> Outcome<T>.getOrNull(): T? = (this as? Outcome.Success)?.value

fun <T> Outcome<T>.errorOrNull(): AppError? = (this as? Outcome.Failure)?.error

/**
 * Runs [block] and converts failures into [Outcome.Failure] via [classify].
 * [CancellationException] is always rethrown so structured concurrency keeps working.
 */
suspend fun <T> outcomeOf(
    classify: (Throwable) -> AppError = ::defaultClassify,
    block: suspend () -> T,
): Outcome<T> = try {
    Outcome.Success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: AppErrorException) {
    Outcome.Failure(e.error)
} catch (e: Exception) {
    Outcome.Failure(classify(e))
}

fun defaultClassify(error: Throwable): AppError = when (error) {
    is AppErrorException -> error.error
    is java.net.SocketTimeoutException -> AppError.Timeout
    is java.io.InterruptedIOException -> AppError.Timeout
    is java.io.IOException -> AppError.Network
    is IllegalArgumentException -> AppError.InvalidInput(error.message ?: "invalid input")
    else -> AppError.Unexpected(error::class.simpleName)
}
