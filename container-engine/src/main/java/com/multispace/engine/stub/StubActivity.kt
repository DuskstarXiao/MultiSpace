package com.multispace.engine.stub

import android.app.Activity
import android.os.Bundle

/**
 * Static placeholder Activity pool declared in sandbox-shell/AndroidManifest.xml.
 * At runtime, HCallbackHook intercepts LaunchActivityItem before these classes are instantiated
 * and swaps in the real target Activity class from TargetAppLoader.
 */
open class StubActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        android.util.Log.w("MS_StubActivity", "StubActivity fallback executed without swap: ${javaClass.name}")
        finish()
    }

    class P0 : StubActivity()
    class P1 : StubActivity()
    class P2 : StubActivity()
    class P3 : StubActivity()
    class P4 : StubActivity()
    class P5 : StubActivity()
    class P6 : StubActivity()
    class P7 : StubActivity()
    class P8 : StubActivity()
    class P9 : StubActivity()
}

open class StubDialogActivity : StubActivity() {
    class P0 : StubDialogActivity()
    class P1 : StubDialogActivity()
    class P2 : StubDialogActivity()
    class P3 : StubDialogActivity()
    class P4 : StubDialogActivity()
    class P5 : StubDialogActivity()
    class P6 : StubDialogActivity()
    class P7 : StubDialogActivity()
    class P8 : StubDialogActivity()
    class P9 : StubDialogActivity()
}
