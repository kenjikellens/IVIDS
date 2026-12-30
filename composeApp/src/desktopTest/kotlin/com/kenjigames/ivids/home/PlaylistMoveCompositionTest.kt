package com.kenjigames.ivids.home

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.input.key.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEventType
import org.jetbrains.skia.Bitmap
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.kenjigames.ivids.data.*
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import kotlinx.serialization.json.*
import kotlin.test.*

/** Real offscreen Compose key events exercise the production view and actual local SQLite mutation. */
@OptIn(ExperimentalComposeUiApi::class,InternalComposeUiApi::class)
class PlaylistMoveCompositionTest {
    @Test fun desktopAndTvMoveAndRestoreExactPoster() { verify(false);verify(true) }
    private fun verify(tvLayout: Boolean) {
        val dir=Files.createTempDirectory("ivids-playlist-move").toFile()
        try {
            val factory=DesktopLibrary(dir)
            dir.resolve("library-v1.json").writeText(buildJsonObject {
                put("version",1);put("activeId","anon");put("global",buildJsonObject{});put("searches",buildJsonArray{});put("profiles",buildJsonArray{add(buildJsonObject{
                    put("id","anon");put("name","Guest");put("history",buildJsonArray{});put("favorites",buildJsonArray{})
                    put("playlists",buildJsonArray{add(buildJsonObject{put("id","test");put("name","Move Test");put("items",buildJsonArray{
                        repeat(7){i->add(buildJsonObject{put("id",if(i==1)1 else i+1);put("media_type",if(i==1)"tv" else "movie");put("title","Fixture $i");put("addedAt",1)})}
                    })})})
                })})
            }.toString())
            val library=CatalogLibrary({42L}){operation->val store=factory.open();try{operation(store)}finally{store.close()}}
            val coordinator=CatalogPlaylistCoordinator(library)
            runBlocking{coordinator.refresh()};coordinator.select("test")
            val original=assertNotNull(coordinator.profile).playlists.single()
            val target=original.items[1]
            val opened=mutableListOf<Media>();val commits=mutableListOf<Pair<Int,Int>>()
            val view=PlaylistDetailView({""},{_,fallback->fallback})
            val scene=ImageComposeScene(500,700,layoutDirection=LayoutDirection.Ltr){
                MaterialTheme {
                    val list=coordinator.profile!!.playlists.single()
                    view.Content("anon",list,false,tvLayout,500.dp,coordinator.busy,PlaylistDetailActions(
                        back={},browse={},open={opened+=it},play={},edit={},delete={},move={from,to->
                            commits+=from to to;coordinator.move("anon",list,from,to)
                        },remove={}))
                }
            }
            val driver=SceneDriver(scene)
            try {
                driver.render()
                driver.openMoveMenu(186) // Actual second poster gear and popup Move Item row.
                driver.press(Key.DirectionDown)
                driver.press(Key.DirectionLeft)
                assertEquals(listOf(1 to 5,5 to 4),commits)
                assertTrue(opened.isEmpty())
                driver.click(55f,120f) // Another poster exits Move Mode without opening itself.
                assertTrue(opened.isEmpty())
                driver.press(Key.Enter) // Real focused poster opens the original typed TV title.
                assertEquals(listOf(target.media),opened)
                val retained=runBlocking{library.profile()}.playlists.single()
                assertEquals(target,retained.items[4]);assertEquals(original.items[0],retained.items[0])
                assertEquals(7,retained.items.size)
            } finally {scene.close()}
            verifyParentBack(library, tvLayout)
        } finally {dir.deleteRecursively()}
    }
    /** Real CatalogScreen preview key handler exits Move Mode, then returns to the collection. */
    private fun verifyParentBack(library: CatalogLibrary, television:Boolean) {
        val requests=mutableListOf<CatalogRequest>()
        val leaves=mutableListOf<String>()
        val source=object:CatalogResponseSource {
            override suspend fun response(request:CatalogRequest):JsonElement { requests+=request; error("Unexpected catalog request") }
            override fun close()=Unit
        }
        val navigation=object:CatalogNavigation {
            override fun leave(route:String,title:HomeTitle?,season:Int?,episode:Int?,trailer:String?) { leaves+=route }
            override fun search(query:String)=Unit
            override fun openSettings(target:CatalogSettingsTarget)=Unit
            override fun signOut()=Unit
            override fun saveSettings(values:ProfilePreferences)=Unit
        }
        val before=runBlocking{library.profile()}.playlists.single()
        val screen=CatalogScreen(CatalogService(source,"",false,"","#46d369"),
            if(television)HomeLayout.Television else HomeLayout.Desktop,navigation,"",library,
            CatalogProfileInput(ProfilePreferences("en","#46d369",false,false),listOf("en"),null),
            CatalogResumeState(HomeDestination.Playlists,listId="test").encode())
        val scene=ImageComposeScene(620,700,layoutDirection=LayoutDirection.Ltr){screen.Content()}
        val driver=SceneDriver(scene)
        try {
            driver.render()
            assertEquals("playlist-detail",screen.playlistEvidenceScreen())
            driver.openMoveMenu(270) // Actual second poster in the parent rail/layout.
            driver.press(Key.DirectionRight)
            val moved=runBlocking{library.profile()}.playlists.single()
            assertEquals(before.items[1],moved.items[2]) // Confirms actual menu selection and committed move.
            driver.press(Key.Escape)
            assertEquals("playlist-detail",screen.playlistEvidenceScreen())
            driver.press(Key.Escape)
            assertEquals("playlists",screen.playlistEvidenceScreen())
            assertTrue(requests.isEmpty());assertTrue(leaves.isEmpty())
        } finally {scene.close()}
    }

    /** Drives actual pixels/events, without calling the view's menu or move callbacks. */
    private class SceneDriver(private val scene:ImageComposeScene) {
        private var frame=0L
        fun render(){Snapshot.sendApplyNotifications();repeat(12){frame+=16_666_667L;scene.render(frame).close()}}
        fun press(key:Key){scene.sendKeyEvent(KeyEvent(key,KeyEventType.KeyDown));scene.sendKeyEvent(KeyEvent(key,KeyEventType.KeyUp));render()}
        fun click(x:Float,y:Float){
            val point=Offset(x,y)
            scene.sendPointerEvent(PointerEventType.Press,point,button=PointerButton.Primary)
            scene.sendPointerEvent(PointerEventType.Release,point,button=PointerButton.Primary)
            render()
        }
        fun openMoveMenu(x:Int){
            // Locate the actual rendered #242424 circular gear. Material3 enforces a 48dp
            // minimum interactive surface even when the requested size is 32dp (TV can
            // retain the smaller background). Measure the connected fill, not a guessed chord.
            val gear=scene.render(frame).use { image -> Bitmap.makeFromImage(image).use { bitmap ->
                val color=0xff242424.toInt()
                val candidates=(200..330).filter { bitmap.getColor(x+10,it)==color }
                assertTrue(candidates.isNotEmpty(),"Visible gear not found at x=$x")
                val seed=(x+10) to candidates[candidates.size/2]
                val points=mutableSetOf(seed)
                val queue=ArrayDeque<Pair<Int,Int>>().apply{add(seed)}
                while(queue.isNotEmpty()) {
                    val (cx,cy)=queue.removeFirst()
                    for(next in listOf(cx-1 to cy,cx+1 to cy,cx to cy-1,cx to cy+1)) {
                        if(next.first in x-32..x+32 && next.second in 190..350 &&
                            bitmap.getColor(next.first,next.second)==color && points.add(next)) queue.add(next)
                    }
                }
                val left=points.minOf{it.first};val right=points.maxOf{it.first}
                val top=points.minOf{it.second};val bottom=points.maxOf{it.second}
                val width=right-left+1;val height=bottom-top+1
                val centerX=(left+right)/2f;val centerY=(top+bottom)/2f
                assertTrue(width in 28..50 && height in 28..50 && kotlin.math.abs(width-height)<=3 &&
                    kotlin.math.abs(centerX-x)<=8 && points.size in 400..2000,
                    "Unexpected gear bounds [$left,$top,$right,$bottom] at x=$x (${points.size} pixels)")
                Triple(centerX,centerY,bottom.toFloat())
            } }
            click(gear.first,gear.second)
            // The actual popup's second 48dp row follows the first (Play) and 8dp padding.
            click(gear.first+20f,gear.third+80f)
        }
    }

}
