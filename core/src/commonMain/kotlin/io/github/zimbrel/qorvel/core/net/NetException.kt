package io.github.zimbrel.qorvel.core.net

/**
 * Typed network failures. Messages never carry the request address and no cause is chained:
 * addresses may hold source credentials, and the engine's exceptions quote them.
 */
sealed class NetException(message: String) : Exception(message) {

    class ConnectTimeout : NetException("connect timeout expired")
    class ReadTimeout : NetException("read timeout expired")
    class TooManyRedirects : NetException("too many redirects")

    /** A redirect pointed to another host: refused, so request headers (cookie, token) stay on their host. */
    class CrossHostRedirect : NetException("redirect to another host refused")

    class InvalidAddress : NetException("invalid address")
    class HttpStatus(val code: Int) : NetException("HTTP status $code")

    /** Any other transport failure (unknown host, refused, reset, TLS); [kind] names the engine's exception class. */
    class Transport(val kind: String) : NetException("transport failure: $kind")

    /** The whole request, body included, outlasted [NetConfig.requestTimeout], or the shorter limit its caller set. */
    class RequestTimeout : NetException("request timeout expired")

    /** Stopped, or not sent: the app went behind another, and asks nothing of a server from there. */
    class Behind : NetException("app behind another")

    /** Not sent: the server refused a request a moment ago, and this one can wait. */
    class Resting : NetException("server left alone after a failure")

    /** Not sent: what [askedOnlyIf] asks was no longer true as it was about to leave. Neither the server nor the network has anything to do with it. */
    class Withheld : NetException("no longer to be asked")

    /** A failure of the client that is not a transport one (closed client, engine bug); [kind] names its class. */
    class Unexpected(val kind: String) : NetException("unexpected failure: $kind")
}
