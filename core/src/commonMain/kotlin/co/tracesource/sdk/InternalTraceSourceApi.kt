package co.tracesource.sdk

/** Shared between our own modules. It can change in any release, so apps must not use it. */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR, message = "Internal to the TraceSource SDK.")
@Retention(AnnotationRetention.BINARY)
@Target(
    AnnotationTarget.CLASS,
    AnnotationTarget.FUNCTION,
    AnnotationTarget.PROPERTY,
    AnnotationTarget.CONSTRUCTOR,
)
public annotation class InternalTraceSourceApi
