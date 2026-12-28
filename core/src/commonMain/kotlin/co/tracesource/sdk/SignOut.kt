package co.tracesource.sdk

/** What [Session.signOut] did. */
public sealed interface SignOut {
    /** Signed out. Nothing of this person is left on the phone. */
    public data object Done : SignOut

    /** Not signed out: this is not on the server yet, and signing out would lose it. */
    public class Waiting internal constructor(
        /** Clock times that can still be sent. */
        public val taps: Int,
        /** Clock times the server refused, and that the person has not seen. */
        public val refusedTaps: Int,
        /** Photos that can still be sent. */
        public val photos: Int,
    ) : SignOut
}
