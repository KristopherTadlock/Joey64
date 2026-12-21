package com.joeysretro.joey64.video

import android.content.Context
import com.joeysretro.joey64.platform.AndroidJoeyPlatform

/** Android entry point for the shared [ResNote] (the game screen keeps the GPU it found). */
fun ResNote.remember(context: Context, familyKey: String) = remember(AndroidJoeyPlatform(context), familyKey)
