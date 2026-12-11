// PROTOTYPE — throwaway M7 clipboard probe. Not part of the product build.
//
// No Kotlin plugin on purpose: both probe apps are plain Java + framework views,
// so the build has zero third-party dependencies and cannot fail for a reason
// that has nothing to do with the clipboard question being tested.
plugins {
    id("com.android.application") version "9.4.1" apply false
}
