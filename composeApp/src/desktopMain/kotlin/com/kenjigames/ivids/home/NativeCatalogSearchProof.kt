package com.kenjigames.ivids.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import java.awt.Rectangle
import java.awt.Window
import java.awt.image.BufferedImage
import java.io.File
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Collections
import java.util.IdentityHashMap
import java.util.UUID
import javax.accessibility.AccessibleAction
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.accessibility.AccessibleState
import javax.imageio.ImageIO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

internal sealed interface NativeSearchLaunch {
    data object Normal : NativeSearchLaunch
    data object Rejected : NativeSearchLaunch
    data class Verified(val proof: NativeCatalogSearchProof) : NativeSearchLaunch
}

/** Fail closed before any normal catalog, profile or HTTP client is constructed. */
internal object NativeSearchLaunchPolicy {
    private const val OFFLINE_JAVA = "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1"
    fun decide(args: Array<String>, environment: (String)->String? = System::getenv,
               property: (String)->String? = System::getProperty,
               selectProxy: (URI)->List<Proxy>? = { ProxySelector.getDefault()?.select(it) }): NativeSearchLaunch {
        if(environment("IVIDS_NATIVE_SEARCH_PROOF")==null) return NativeSearchLaunch.Normal
        return runCatching {
            require(args.contentEquals(arrayOf("--catalog")) && environment("IVIDS_NATIVE_LIVE_PROOF")==null)
            require(environment("IVIDS_NATIVE_SEARCH_PROOF")=="fixed-v1" && environment("IVIDS_PARITY_CAPTURE")=="guest-fixture" && environment("JAVA_TOOL_OPTIONS")==OFFLINE_JAVA)
            val token=requireNotNull(environment("IVIDS_SEARCH_TOKEN")); require(token.matches(Regex("[a-f0-9]{64}")))
            val session=requireNotNull(environment("IVIDS_GUIDE_SESSION")); require(UUID.fromString(session).toString()==session)
            for(scheme in listOf("http","https")) require(property("$scheme.proxyHost")=="127.0.0.1" && property("$scheme.proxyPort")=="1")
            val proxy=requireNotNull(selectProxy(URI("https://api.themoviedb.org/3/discover/movie"))?.singleOrNull())
            val address=proxy.address() as InetSocketAddress
            require(proxy.type()==Proxy.Type.HTTP && address.hostString=="127.0.0.1" && address.port==1)
            val directory=File(requireNotNull(environment("IVIDS_DATA_ROOT"))).absoluteFile
            val root=File(requireNotNull(environment("TEMP"))).resolve("IVIDS-ReleaseProof/scratch").absoluteFile
            require(root.canonicalFile==root && directory.canonicalFile==directory && directory.parentFile==root && directory.isDirectory && directory.name.matches(Regex("desktop-parity-[a-f0-9]{32}")))
            require(read(directory.resolve("guest-fixture.marker"),20)=="synthetic data only\n")
            val grant=Json.parseToJsonElement(read(directory.resolve("native-search-grant.json"),512)).jsonObject
            val digest=MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
            require(grant==buildJsonObject{put("version",1);put("owner","anon");put("session",session);put("tokenDigest",digest)})
            // Synthetic library only, validated before the normal GuideHost is allowed to open it.
            val library=Json.parseToJsonElement(read(directory.resolve("library-v1.json"),65536)).jsonObject
            require(library["activeId"]==JsonPrimitive("anon") && library["profiles"]?.jsonArray?.singleOrNull()?.jsonObject?.get("id")==JsonPrimitive("anon"))
            val settings=Json.parseToJsonElement(requireNotNull(environment("IVIDS_CATALOG"))).jsonObject
            require(settings["account"]==null || settings["account"]==JsonNull)
            require(settings["resume"]==buildJsonObject{put("section","Search");put("query","")})
            // Atomically consume the single host grant. A failed process or a repeated decision cannot reuse it.
            Files.writeString(directory.resolve("native-search-claim.json").toPath(), grant.toString(),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
            NativeSearchLaunch.Verified(NativeCatalogSearchProof(directory))
        }.getOrElse { NativeSearchLaunch.Rejected }
    }
    private fun read(file: File, max: Int): String {
        require(file.canonicalFile==file.absoluteFile && file.isFile && file.length() in 1L..max.toLong())
        val bytes=Files.newInputStream(file.toPath(),StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS).use{it.readNBytes(max+1)}
        require(bytes.size in 1..max)
        return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }
}

/** Genuine app-owned proof; no programmatic business callbacks or synthetic result data returned to the host. */
internal class NativeCatalogSearchProof(private val directory: File) {
    val source=FixedCatalogSearchSource()
    private val order=listOf("tv:1","movie:1","movie:2","tv:3")
    private val labels=listOf("Fixture Series Winner","Fixture Film Shared","Fixture Film Tie","Fixture Series Tie")
    private val stage=directory.resolve("native-search-stage.txt")
    private fun note(value: String) { runCatching { stage.appendText("$value\n") } }
    private data class VisibleAction(val action: AccessibleAction, val bounds: Rectangle, val focused: Boolean)

    @Composable fun Content(window: Window, screen: CatalogScreen, exit: ()->Unit, content: @Composable ()->Unit) {
        val layer=rememberGraphicsLayer()
        Box(Modifier.fillMaxSize().drawWithContent { layer.record{this@drawWithContent.drawContent()};drawLayer(layer) }) { content() }
        LaunchedEffect(window,screen) {
            note("VERIFIED")
            try {
                check(waitState(screen){it.search&&it.query.isEmpty()&&!it.loading&&!it.failed&&it.page==1&&it.rows.isEmpty()&&it.more&&source.counts()["movie1"]==1&&source.counts()["tv1"]==1}!=null)
                note("EMPTY_MORE")
                check(activate(window,layer,"Load more","empty"));note("LOAD_MORE_CLICKED")
                val before=checkNotNull(waitState(screen){it.search&&!it.loading&&!it.failed&&it.page==2&&!it.more&&it.rows==order&&it.selected==null})
                note("RANKED_PAGE")
                // Prove the visual reading order from real visible accessibility bounds, not only model order.
                val cards=checkNotNull(waitCards(window))
                check(cards.zipWithNext().all { (a,b)-> a.bounds.y < b.bounds.y || (a.bounds.y==b.bounds.y && a.bounds.x<b.bounds.x) })
                check(activate(window,layer,labels.first(),"results"));note("CARD_CLICKED")
                check(waitState(screen){it.selected=="tv:1"&&!it.loading&&!it.failed&&it.detailsReady}!=null)
                check(activate(window,layer,"Back","detail"));note("BACK_CLICKED")
                check(waitState(screen){it.search&&!it.loading&&!it.failed&&it.selected==null&&it.rows==order&&it.page==2&&it.firstIndex==before.firstIndex&&it.firstOffset==before.firstOffset}!=null)
                check(waitButton(window,labels.first(),focused=true)!=null)
                check(capture(layer,"restored"));note("RESTORED")
                val counts=source.counts();check(counts.values.all{it==1})
                Files.writeString(directory.resolve("native-search-receipt.json").toPath(),buildJsonObject{
                    put("loadMore",true);put("card",true);put("back",true);put("restored",true)
                    put("order",buildJsonArray{order.forEach{add(it)}});put("counts",buildJsonObject{counts.forEach{(key,value)->put(key,value)}})
                }.toString(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)
                exit()
            } catch(cancelled: kotlinx.coroutines.CancellationException){throw cancelled}
            catch(_: Exception){note("FAILED");runCatching{capture(layer,"failure")};exit()}
        }
    }
    private suspend fun waitState(screen: CatalogScreen, accept:(CatalogSearchEvidence)->Boolean): CatalogSearchEvidence? {
        repeat(40){val state=screen.searchEvidence();if(accept(state))return state;delay(150)};return null
    }
    private suspend fun waitCards(window: Window): List<VisibleAction>? {
        repeat(40){val cards=labels.mapNotNull{findButton(window,it)};if(cards.size==labels.size)return cards;delay(150)};return null
    }
    private suspend fun waitButton(window: Window,label:String,focused:Boolean=false): VisibleAction? {
        repeat(40){val button=findButton(window,label);if(button!=null&&(!focused||button.focused))return button;delay(150)};return null
    }
    private suspend fun activate(window: Window,layer: GraphicsLayer,label:String,shot:String): Boolean {
        val button=waitButton(window,label)?:return false
        delay(300)
        if(!capture(layer,shot))return false
        val current=findButton(window,label)?:return false
        return current.bounds==button.bounds&&current.action.doAccessibleAction(0)
    }
    private suspend fun capture(layer: GraphicsLayer,name:String): Boolean {
        val bitmap=layer.toImageBitmap();if(bitmap.width<=0||bitmap.height<=0||bitmap.width.toLong()*bitmap.height>16_777_216L)return false
        val pixels=IntArray(bitmap.width*bitmap.height);bitmap.readPixels(pixels)
        return withContext(Dispatchers.IO){val image=BufferedImage(bitmap.width,bitmap.height,BufferedImage.TYPE_INT_ARGB);image.setRGB(0,0,image.width,image.height,pixels,0,image.width);val out=directory.resolve("native-search-$name.png");check(out.createNewFile());ImageIO.write(image,"png",out)&&out.length() in 1025L..16_777_216L}
    }
    /** Only actual unique showing buttons belonging to the exact Compose window may activate. */
    private fun findButton(window: Window,label:String): VisibleAction? = runCatching {
        if(!window.isShowing||!window.isVisible||!window.isEnabled)return@runCatching null
        val bounds=Rectangle(window.locationOnScreen,window.size)
        val queue=ArrayDeque<AccessibleContext>().apply{add(window.accessibleContext?:return@runCatching null)}
        val visited=Collections.newSetFromMap(IdentityHashMap<AccessibleContext,Boolean>())
        var match:VisibleAction?=null
        while(queue.isNotEmpty()&&visited.size<512){
            val node=queue.removeFirst();if(!visited.add(node))continue
            // Compose desktop maps semantic Role.Button to PUSH_BUTTON; icon-only Back uses description.
            val exactLabel=node.accessibleName==label || (label=="Back" && node.accessibleDescription==label)
            if(node.accessibleRole==AccessibleRole.PUSH_BUTTON&&exactLabel){
                val action=node.accessibleAction?:return@runCatching null;val component=node.accessibleComponent?:return@runCatching null
                if(match!=null||action.accessibleActionCount!=1||action.getAccessibleActionDescription(0)!="click"||!component.isShowing||!component.isVisible||!component.isEnabled)return@runCatching null
                val rect=Rectangle(component.locationOnScreen,component.size);if(rect.isEmpty||!bounds.contains(rect))return@runCatching null
                match=VisibleAction(action,rect,node.accessibleStateSet.contains(AccessibleState.FOCUSED))
            }
            val count=node.accessibleChildrenCount;if(count !in 0..512||queue.size+count>512)return@runCatching null
            for(i in 0 until count)node.getAccessibleChild(i)?.accessibleContext?.let(queue::addLast)
        }
        if(queue.isEmpty())match else null
    }.getOrNull()
}
