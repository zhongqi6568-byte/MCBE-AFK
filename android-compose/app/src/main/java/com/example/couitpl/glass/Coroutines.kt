package com.example.couitpl.glass

import kotlinx.coroutines.android.awaitFrame as kotlinxAwaitFrame

suspend fun awaitFrame() {
    kotlinxAwaitFrame()
}
