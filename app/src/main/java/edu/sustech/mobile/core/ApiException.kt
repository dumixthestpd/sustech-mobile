package edu.sustech.mobile.core

/**
 * Every service failure the app can raise.
 *
 * The flags exist so the UI never has to guess at a cause:
 *  - [offCampus]: the service refused the request from outside the campus
 *    network (PMS answers 403 "Access forbidden", or HTTP 200 with its
 *    campus-only page). PMS is campus-only, so this says nothing about the
 *    account.
 *  - [signInRequired]: the session is gone or was never established; the caller
 *    re-authenticates from the stored account.
 *  - [refused]: the service *answered* and rejected the credentials. Only this
 *    one justifies telling the user their account is wrong — a network failure,
 *    an off-campus reply or a 5xx must never be reported as bad credentials.
 *  - [httpStatus]: the actual response code when the server supplied one.
 */
open class ApiException(
    message: String,
    val offCampus: Boolean = false,
    val signInRequired: Boolean = false,
    val refused: Boolean = false,
    val httpStatus: Int? = null,
    val signInIssue: SignInIssue? = null,
) : Exception(message)

/** Only explicit rejection establishes bad credentials. */
enum class SignInIssue { CREDENTIALS, INTERACTIVE, THROTTLED, INCOMPLETE }

/**
 * What a service's status line should say when its probe fails.
 *
 * A service that only answers on campus reports a plain network error off campus,
 * which reads as "this service is broken" while it is working perfectly there — so
 * the two facts are told apart here rather than by the wording of an exception.
 */
enum class SessionProbe {
    /** Signed in and reachable. */
    OK,

    /** Could not be reached at all: for a campus-only service, that is a location. */
    UNREACHABLE,

    /** Answered, but refuses to serve this account (405 / similar). */
    REFUSED,

    /** Answered with a real problem worth its own message. */
    FAILED,
}

/** [error] as a status line, per [SessionProbe]. */
fun sessionProbe(error: Throwable?): SessionProbe = when {
    error == null -> SessionProbe.OK
    error is ApiException && (error.offCampus || error.httpStatus == null) -> SessionProbe.UNREACHABLE
    error is ApiException && error.httpStatus == 405 -> SessionProbe.REFUSED
    else -> SessionProbe.FAILED
}
