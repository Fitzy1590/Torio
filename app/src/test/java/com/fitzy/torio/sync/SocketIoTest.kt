package com.fitzy.torio.sync

import org.junit.Assert.*
import org.junit.Test

class SocketIoTest {
    @Test fun framesAreClassified() {
        assertEquals(SocketIo.Frame.Open, SocketIo.parse("0{\"sid\":\"x\",\"pingInterval\":25000}"))
        assertEquals(SocketIo.Frame.Ping, SocketIo.parse("2"))
        assertEquals(SocketIo.Frame.Connected, SocketIo.parse("40{\"sid\":\"y\"}"))
    }
    @Test fun authEventFormat() = assertEquals("42[\"auth\",\"tok\"]", SocketIo.event("auth", "tok"))
    @Test fun progressEventIsParsed() {
        val f = SocketIo.parse("""42["user_item_progress_updated",{"id":"p1","sessionId":"s","deviceDescription":"Pixel","data":{"libraryItemId":"li_1","currentTime":120.5,"duration":3600.0,"isFinished":false,"lastUpdate":1700000000000}}]""")
        val e = f as SocketIo.Frame.Event
        assertEquals("user_item_progress_updated", e.name)
        val p = SocketIo.itemProgress(e.data)!!
        assertEquals("li_1", p.itemId); assertEquals(120.5, p.remote.currentSec, 0.0); assertEquals(1700000000000L, p.remote.lastUpdateMs)
    }
    @Test fun garbageIsOther() = assertEquals(SocketIo.Frame.Other, SocketIo.parse("42[not json"))
}
