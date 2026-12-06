# Kotlin compiles some stdlib facades (SequencesKt, CollectionsKt, ...) as a chain of
# package-private classes that must stay in one package. R8 repackaged one link of the
# SequencesKt chain and the release build crashed on start with IllegalAccessError
# ("kotlin.sequences.d extended by class xp2 is inaccessible"). Keep the stdlib's and
# coroutines' package names; their classes are still shrunk and renamed.
-keeppackagenames kotlin.**,kotlinx.**
