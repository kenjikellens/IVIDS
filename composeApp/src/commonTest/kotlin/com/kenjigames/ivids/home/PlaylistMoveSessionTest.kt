package com.kenjigames.ivids.home

import com.kenjigames.ivids.data.Media
import com.kenjigames.ivids.data.Playlist
import com.kenjigames.ivids.data.PlaylistItem
import kotlin.test.*

class PlaylistMoveSessionTest {
    private val movie=PlaylistItem(Media("1","movie","Movie"),1)
    private val tv=PlaylistItem(Media("1","tv","TV"),2)
    private val list=Playlist("x","List",1,listOf(movie,tv)+List(5){PlaylistItem(Media("${it+2}","movie","Film"),3L+it)})
    @Test fun directionalTargetsMatchWebGridAndPartialRow() {
        fun target(i:Int,d:PlaylistMoveDirection)=PlaylistGridMovePolicy.target(i,7,4,d)
        assertEquals(0,target(0,PlaylistMoveDirection.Left));assertEquals(6,target(6,PlaylistMoveDirection.Right))
        assertEquals(1,target(5,PlaylistMoveDirection.Up));assertEquals(6,target(3,PlaylistMoveDirection.Down))
        assertEquals(6,target(6,PlaylistMoveDirection.Down));assertEquals(4,target(3,PlaylistMoveDirection.Right))
        assertEquals(2,PlaylistGridMovePolicy.target(2,7,0,PlaylistMoveDirection.Down))
    }
    @Test fun acceptsOnlyActualReceiptAndPreservesTypedKey() {
        val session=PlaylistMoveSession();assertTrue(session.enter("a",list,tv,false))
        assertEquals(PlaylistMediaKey("tv","1"),session.movingKey)
        val command=assertNotNull(session.request("a",list,4,PlaylistMoveDirection.Down,false))
        assertEquals(1,command.from);assertEquals(5,command.to)
        assertNull(session.request("a",list,4,PlaylistMoveDirection.Left,false))
        val committed=list.copy(items=command.expected)
        session.complete(command,PlaylistMoveReceipt("a","x",PlaylistMediaKey.of(tv),5,committed.items))
        assertTrue(session.active);assertEquals(PlaylistMediaKey.of(tv),session.focus?.key)
        // Old UI closure cannot issue a stale index even immediately after the receipt.
        assertNull(session.request("a",list,4,PlaylistMoveDirection.Left,false))
        val next=assertNotNull(session.request("a",committed,4,PlaylistMoveDirection.Left,false));assertEquals(5,next.from);assertEquals(4,next.to)
        session.complete(next,null);assertFalse(session.active)
        assertEquals(PlaylistMediaKey.of(tv),session.focus?.key)
    }
    @Test fun backAndProfileReplacementNeverReactivateLateReceipt() {
        val session=PlaylistMoveSession();session.enter("a",list,tv,false)
        val command=assertNotNull(session.request("a",list,4,PlaylistMoveDirection.Down,false))
        assertTrue(session.exit());assertFalse(session.active);assertTrue(session.waiting)
        session.complete(command,PlaylistMoveReceipt("a","x",PlaylistMediaKey.of(tv),command.to,command.expected))
        assertFalse(session.active);assertFalse(session.waiting);assertEquals(PlaylistMediaKey.of(tv),session.focus?.key)
        session.enter("a",list,tv,false);val stale=assertNotNull(session.request("a",list,4,PlaylistMoveDirection.Down,false))
        session.reconcile("b",list);session.complete(stale,PlaylistMoveReceipt("a","x",PlaylistMediaKey.of(tv),stale.to,stale.expected))
        assertFalse(session.active);assertNull(session.focus)
        assertFalse(session.enter("b",list.copy(id=Playlist.HISTORY_ID),movie,false))
    }
}
