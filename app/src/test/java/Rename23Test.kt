package com.abdallahaler.admglass.downloads

import com.abdallahaler.admglass.db.Task
import com.abdallahaler.admglass.db.State
import org.junit.Assert.*
import org.junit.Test

class Rename23Test {
    private val task=Task(name="old.mp4",url="https://cdn.invalid/xyz",state=State.DOWNLOADING,bytes=4096L,stateFile="old.state")
    @Test fun keepExtensionAndRealContainer() {
        val name=chosenFilename(task.name,"الحلقة ٢.mp4")
        assertEquals("الحلقة ٢.mp4",name)
        val renamed=task.copy(name=name,filenameOrigin="USER_MANUAL")
        assertEquals("الحلقة ٢.webm",publishedMediaName(renamed,"anonymous.webm"))
        assertEquals("original.mkv",publishedMediaName(task,"original.mkv"))
        assertTrue(task.liveRenameAllowed())
        assertFalse(task.copy(state=State.VERIFYING).liveRenameAllowed())
        assertFalse(task.copy(formatSelector="subs:ar").liveRenameAllowed())
    }
    @Test fun rejectPathsAndBlank() {
        for (name in listOf("..","../clip","/sdcard/clip"," ")) assertTrue(runCatching { chosenFilename(task.name,name) }.isFailure)
    }
}
