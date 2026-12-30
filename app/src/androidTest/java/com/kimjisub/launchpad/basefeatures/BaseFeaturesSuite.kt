package com.kimjisub.launchpad.basefeatures

import org.junit.runner.RunWith
import org.junit.runners.Suite

/** Offline preflight subset. Platform-language assumptions are reported separately below API 33. */
@RunWith(Suite::class)
@Suite.SuiteClasses(
    LibraryAndFileTest::class,
    RetiredShareLinkTest::class,
    TouchPlaybackTest::class,
    ZeroDurationLedTest::class,
    PadEdgeTouchTest::class,
    MultiTouchPadModeTest::class,
    MultiTouchSlideModeTest::class,
    MouseInputTest::class,
    MixedPointerInputTest::class,
    HeldPadLayoutChangeTest::class,
    HeldPadLeavingScreenTest::class,
    RotationPlaybackTest::class,
    TransportAndLifecycleTest::class,
    VirtualMidiTest::class,
    com.kimjisub.launchpad.MidiAppConnectionTest::class,
    SharedMidiPadTest::class,
    OptionWindowInputTest::class,
    StoreDownloadTest::class,
    StoreGuideTest::class,
    AppearanceAndInsetsTest::class,
    SearchKeyboardLayoutTest::class,
    SearchWindowReturnTest::class,
)
class BaseFeaturesSuite
