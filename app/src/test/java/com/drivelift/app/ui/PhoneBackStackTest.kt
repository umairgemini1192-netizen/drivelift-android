package com.drivelift.app.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneBackStackTest {
    @Test
    fun storageToFolderPopsBackToStorageThenPhone() {
        var stack = emptyList<String>()
        stack = PhoneBackStack.push(stack, PhoneBackStack.STORAGE)
        stack = PhoneBackStack.push(stack, PhoneBackStack.folder(300L))
        assertEquals(300L, PhoneBackStack.bucketOf(stack.lastOrNull()))

        stack = PhoneBackStack.pop(stack)
        assertEquals(listOf(PhoneBackStack.STORAGE), stack)

        stack = PhoneBackStack.pop(stack)
        assertEquals(emptyList<String>(), stack)
    }

    @Test
    fun storageIntelligenceFolderChainPopsOneStepAtATime() {
        var stack = emptyList<String>()
        stack = PhoneBackStack.push(stack, PhoneBackStack.STORAGE)
        stack = PhoneBackStack.push(stack, PhoneBackStack.STORAGE_INTELLIGENCE)
        stack = PhoneBackStack.push(stack, PhoneBackStack.folder(100L))

        stack = PhoneBackStack.pop(stack)
        assertEquals(PhoneBackStack.STORAGE_INTELLIGENCE, stack.lastOrNull())
        stack = PhoneBackStack.pop(stack)
        assertEquals(PhoneBackStack.STORAGE, stack.lastOrNull())
        stack = PhoneBackStack.pop(stack)
        assertNull(stack.lastOrNull())
    }

    @Test
    fun encodeDecodeRoundTripsAndDeduplicates() {
        var stack = PhoneBackStack.push(emptyList(), PhoneBackStack.STORAGE)
        stack = PhoneBackStack.push(stack, PhoneBackStack.CLEANER)
        stack = PhoneBackStack.push(stack, PhoneBackStack.STORAGE)
        assertEquals(listOf(PhoneBackStack.CLEANER, PhoneBackStack.STORAGE), stack)
        val encoded = PhoneBackStack.encode(stack)
        assertEquals(stack, PhoneBackStack.decode(encoded))
        assertEquals(emptyList<String>(), PhoneBackStack.decode(""))
    }

    @Test
    fun clearFoldersPreservesStorageBehindFolder() {
        val stack = listOf(PhoneBackStack.STORAGE, PhoneBackStack.folder(42L))
        assertEquals(listOf(PhoneBackStack.STORAGE), PhoneBackStack.clearFolders(stack))
    }
}
