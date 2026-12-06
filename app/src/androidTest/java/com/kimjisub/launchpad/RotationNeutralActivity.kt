package com.kimjisub.launchpad

import android.app.Activity

/**
 * A blank full-screen window with no orientation of its own, in a process of its own. With it in
 * front of the home screen, Android no longer applies the home screen's fixed orientation, so a
 * rotation it saved for that screen is put back then and not over a rotation written later
 * (see [DisplaySettings]). It keeps no history, so it closes once another screen comes to the front.
 */
class RotationNeutralActivity : Activity()
