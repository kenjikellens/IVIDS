# IVIDS – architectuur van de Kotlin-app

Deze pagina beschrijft de geïmplementeerde onderdelen voor Android, Android TV en Windows. Het [EERD](EERD.md) geeft alle domeinentiteiten met hun attributen, sleutels en cardinaliteiten. Het [migratieplan](KOTLIN-PLAN.md) bevat de resterende stappen en acceptatieproeven.

## Onderhoud bij iedere wijziging

De gegenereerde inventarissen voor [Kotlin](EERD-GENERATED.md), [Android Java](EERD-JAVA.md) en [JavaScript](EERD-JAVASCRIPT.md) zijn uit de werkelijke broncode afgeleid. `gradlew.bat :composeApp:generateSourceEerd` schrijft ze opnieuw; `:composeApp:verifySourceEerd` controleert de documenten zonder ze te wijzigen. Het logische EERD en fysieke SQLite-schema staan apart.

De Kotlin-app beheert nu zowel het catalogus-profielbeheer (`SettingsController`, `SettingsScreen`) als de versleutelde voorkeurenopslag via `SettingsRepository` en `SecurePreferenceStore` (`AndroidSecurePreferenceStore` met AndroidKeyStore AES-GCM en `DesktopSecurePreferenceStore` met Windows DPAPI). De oude `ProfileSettingsEditor`-brug blijft behouden voor achterwaartse compatibiliteit met bestaande JS-routes.

Android en Windows delen `NativeEpg` (inclusief `iptv-org`-gidsen, taal-EPG en Xtream short-EPG) en een begrensde, gestreamde XMLTV-parser die DTD's weigert. Beide platforms gebruiken `LiveStreamOptimizer`, `SportsProviderCatalog` en de `live_state`-tabel in `library.db` om persoonlijke bronnen, filters en laatst bekeken zender te herstellen.

De VOD-speler (`PlayerSession`, `VodResolver`, `NetworkVodProvider`, `OpenSubtitlesClient`, `StreamProbe`) lost films, series, Real-Debrid-magnets, externe OpenSubtitles v3-ondertitels en trailers zelfstandig op in Kotlin voor Android (`AndroidPlayer`, `AndroidEmbedWebView`, Media3) en Windows (`DesktopVodScreen`, `DesktopVideoEngine`, `DesktopEmbedBridge`).

Wijzig dit bestand in dezelfde wijziging als de betreffende klasse, eigenschap, verantwoordelijkheid, relatie of gegevensstroom. Pas bij wijzigingen aan het domein ook het EERD aan. Houd de SQL-definities onderaan gelijk aan de tabeldefinities in [Library.sq](../composeApp/src/commonMain/sqldelight/com/kenjigames/ivids/db/Library.sq). Voer vanuit de projectmap `gradlew.bat :composeApp:verifyArchitecture` uit. De controle loopt tevens bij de desktoptests en Android-preBuild. Controleer de klassendiagrammen en de relatie met het EERD bij de codebeoordeling.

## Ingangen en eigenaarschap

| Onderdeel | Android en Android TV | Windows |
|---|---|---|
| Bestaande app | MainActivity, WebView en de vertrouwde native brug | Electron, main.js, preload.js en de bestaande webinterface |
| Kotlin | Home opent de gedeelde catalogus (`AndroidHome`), instellingen (`SettingsScreen`), VOD/trailers (`AndroidPlayer`, `AndroidEmbedWebView`) en Live TV (`AndroidLiveGuide`) rechtstreeks in Kotlin. | Electron start de Kotlin-catalogus met `--catalog` (inclusief in-process `SettingsScreen` en `DesktopVodScreen`), de gids met `--live` (`DesktopLive`) en de losse speler met `--vod`. |
| Opslag | AndroidLibrary opent library.db met AndroidSqliteDriver; AndroidSecurePreferenceStore gebruikt AES-GCM in SharedPreferences. | DesktopLibrary opent library.db onder %APPDATA%/ivids; DesktopSecurePreferenceStore gebruikt Windows DPAPI. |
| Video | AndroidVideoEngine beheert Media3 voor Live TV en VOD (Direct HTTP, Real-Debrid en externe ondertitels); AndroidEmbedWebView speelt trailers en ingebedde webservers. | DesktopVideoEngine beheert JavaFX, ondertitel-overlay en StreamProxy; DesktopEmbedBridge opent trailers en webspelers veilig. |
| Gevoelige gegevens | AndroidSecurePreferenceStore (`ivids_settings` AES-GCM) naast SettingsBridge | DesktopSecurePreferenceStore (`settings-v1.dpapi`) en Electron safeStorage |

### Normale Windows-route en buildcontract

De router draagt de actieve profielbibliotheek over en vraagt de vertrouwde IPC-handler om Live TV te openen. `DesktopLiveHost` houdt maximaal één Kotlin-kindproces bij. `GuideHost` kiest de appdatamap van de ouder en meldt na het monteren van het venster dat het klaar is. Pas dan verbergt Electron het bestaande venster. Een normale sluiting herstelt hetzelfde venster; Instellingen geeft een vast routeresultaat terug. Als de native gids niet start, blijft de gewone webgids bereikbaar. Zie de [klassen en relaties](EERD.md#windows-route-naar-kotlin).

De desktop-gids kan bij een native afspeelfout expliciet de bestaande webspeler aanbieden. `LiveFallbackIntent` identificeert de geselecteerde variant met eigenaar, filter, rij-ID en SHA-256 van de oorspronkelijke URL; de URL en headers worden niet overgedragen. `GuideHost` stuurt de intentie via het eenmalige, geauthenticeerde control socket van `DesktopLiveFallbackHost`. Het oudervenster gebruikt deze uitsluitend na normale afsluiting en de vaste resultaatmarker, met controle van de actuele eigenaar. De browser `DesktopLiveFallback` zoekt de exacte variant uitsluitend in de bestaande eigen providercatalogus en start de bekende Live TV-speler via `playChannel`. Bij ontbrekende variant blijft alleen de webgids beschikbaar. De productie-media-proxy en VOD zijn niet aangepast. De afzonderlijke live-drawer meet de kop via `LiveDrawerHeaderPolicy`. Dit zijn bronwijzigingen; de volgende build moet de echte route, het decoderbeeld en responsieve kop verifiëren.

De Gradle-compiler legt voor desktop zowel de bytecode als de gebruikte JDK-API's vast op Java 17. Android blijft op JVM 11. `VerifyDesktopDistribution` leest de daadwerkelijk gebundelde launcherconfiguratie en runtimeversie, vindt de first-party JAR van die launcher en keurt Preview- of te nieuwe classes af. Zowel `npm run dist` als `build.bat` laten de native distributie bouwen en controleren voordat Electron ze verpakt. Dat bewijst bytecodecompatibiliteit, niet dat de gids, netwerkbronnen of videoweergave in gebruik werken.

## Bibliotheek en import

```mermaid
classDiagram
    class LibraryTransfer {
        +capture() Object
        +profile(profile) Object
        +entries(items) Array
        +connect()
    }
    class AndroidLibrary {
        -Context context
        -CoroutineDispatcher worker
        -CompletableJob job
        -CoroutineScope scope
        -Lazy~LibraryStore~ store
        -open() LibraryStore
        +importSnapshot(result)
        +bind(owner, guide)
        +favorite(owner, id, enabled, onFailure)
        +close()
    }
    class DesktopLibrary {
        +DesktopSources sources
        -File directory
        +open() LibraryStore
    }
    class LibraryStore {
        -SqlDriver driver
        -LibraryDatabase database
        -LibraryQueries sql
        +importLibrary(snapshot)
        +activeId() String
        +library(settingsFor) IvidsLibrary
        +bindGuide(owner, guide, file)
        +favorite(owner, id, enabled)
        +lastFile(owner) String
        +close()
    }
    class IvidsLibrary {
        +String activeProfileId
        +GlobalSettings globalSettings
        +List~Profile~ profiles
        +List~String~ recentSearches
        +Profile activeProfile
        +recordSearch(query) IvidsLibrary
    }
    class Profile {
        +String id
        +String name
        +String color
        +ProfileSettings settings
        +List~Playlist~ playlists
        +List~HistoryEntry~ history
        +Boolean isGuest
        +recordWatch(entry) Profile
        +historyPlaylist(name) Playlist
    }
    class Playlist {
        +String id
        +String name
        +Long createdAt
        +List~PlaylistItem~ items
        +Boolean isSystem
        +add(item) Playlist
        +move(fromIndex, toIndex) Playlist
    }
    class PlaylistItem {
        +Media media
        +Long addedAt
        +Int season
        +Int episode
    }
    class HistoryEntry {
        +Media media
        +Long timestamp
        +Int season
        +Int episode
    }
    class Media {
        +String id
        +String mediaType
        +String title
        +String name
        +String posterPath
        +String backdropPath
        +String overview
    }
    LibraryTransfer ..> LibraryStore : JSON versie 1
    MainActivity "1" *-- "1" AndroidLibrary
    AndroidLiveGuide --> AndroidLibrary : gebruikt
    AndroidLibrary ..> LibraryStore : opent
    DesktopLibrary ..> LibraryStore : opent
    LibraryStore "1" *-- "1" LibraryDatabase
    LibraryStore ..> IvidsLibrary : herstelt
    LibraryStore ..> LiveGuide : koppelt favorieten
    IvidsLibrary "1" *-- "1" GlobalSettings
    IvidsLibrary "1" *-- "1..*" Profile
    Profile "1" *-- "1" ProfileSettings
    Profile "1" *-- "0..*" Playlist
    Profile "1" *-- "0..*" HistoryEntry
    Playlist "1" *-- "0..*" PlaylistItem
    PlaylistItem "0..*" --> "1" Media
    HistoryEntry "0..*" --> "1" Media
```

| Klasse | Attributen en relaties |
|---|---|
| GlobalSettings | language, updateMode, uiScale, delayAction. Eén per installatie. |
| ProfileSettings | playerProviders, debridConfig, uiScale, accentColor, m3uUrl, playerProvider, playerBaseUrl, playbackSourceOrder, hasCustomSourceOrder, m3uPlaylists, includeAdult, dataSaver. Eén per profiel. |
| Source | id, name, url, isCustom. De geordende lijsten playerProviders en m3uPlaylists bevatten elk nul of meer bronnen. |
| DebridConfig | primaryAddonUrl, httpAddonUrl. Eén configuratie per ProfileSettings. |
| LibraryTransfer | Het JSON-document bevat version, activeId, global, searches en profiles. Elk profiel bevat id, name, color, playlists, history en favorites. Persoonlijke broninstellingen komen via de aanroeper van library(settingsFor). |

### Gegevensstroom bij de overstap

```mermaid
sequenceDiagram
    participant App as Bestaande app
    participant Transfer as LibraryTransfer
    participant Host as Android of Windows
    participant Store as LibraryStore
    participant SQL as SQLite
    App->>App: Oude sleutels migreren en sessie herstellen
    App->>Transfer: connect()
    alt Android
        Transfer->>Host: library.ready via TrustedNativeBridge
        Host->>Transfer: ividsLibrarySnapshot()
        Transfer-->>Host: JSON zonder PIN of sessietoken
    else Windows
        Transfer->>Host: Electron pagehide en library:export
        Host->>Host: Tijdelijk bestand atomair vervangen
        Host->>Host: DesktopLibrary leest overdracht bij openen gids
    end
    Host->>Store: importLibrary(snapshot)
    Store->>SQL: Transactie openen en profiel controleren
    loop Per eigenaar en collectie
        Store->>SQL: Importversie opvragen
        opt Eerste import
            Store->>SQL: Schrijven en volgorde teruglezen
            Store->>SQL: Import markeren
        end
    end
    alt Alle controles slagen
        Store->>SQL: Commit
    else Fout of dubbele identiteit
        Store->>SQL: Rollback
    end
```

De gast heeft ID `anon`. Een actuele lege playlistcollectie heeft voorrang op de oude sleutel. De import neemt de bestaande accounts en gevonden lokale namespaces mee. De actieve gebruiker, lijsten, geschiedenis en zoekopdrachten worden bij elke overdracht gecontroleerd. De versie 2 van `imported` markeert lokale wijzigingen totdat de webversie dezelfde inhoud terugstuurt. De eerste import van de favorieten blijft eenmalig. Instellingen met bronadressen, PIN’s, sessies en tokens blijven in de platformopslag.

## Live TV-bronnen

De [programmagids](EPG-KOTLIN.md) en [sportbronnen](SPORT-KOTLIN.md) beschrijven de gegevensstromen, attributen en relaties. DesktopLive verwerkt Escape op vensterniveau wanneer de gids actief is. Een actieve zoekopdracht wordt eerst gewist. Het gedempte videopaneel neemt geen toetsenbordfocus over.

De zelfstandige Kotlin-app op Windows opent zonder argumenten of met `--live` de gids. Een expliciet gekozen bestand gaat voor. Bij een gewone start worden persoonlijke bronnen gecombineerd met de publieke catalogus. Zonder persoonlijke bronnen krijgt een beschikbaar, eerder gekozen bestand voorrang op de catalogus. De app gebruikt de meegeleverde [regionale catalogus](../app/src/main/assets/main/logic/livetv/catalogs/regional-sources.js). Gradle verpakt dezelfde module die de webversie gebruikt. Alleen de JSON-array wordt ingelezen. De geïnstalleerde Electron-app behoudt haar eigen startscherm.

```mermaid
classDiagram
    class LiveCatalog {
        +read(module) List~LiveSource~
    }
    class LiveSource {
        +String id
        +String url
        +Int priority
        +String category
        +String country
        +Boolean deferOnLowRam
        +XtreamClient xtream
    }
    class LiveRepository {
        -Map lastGood
        -PlaylistTransport transport
        -M3uReader reader
        +load(sources, publish)
        -read(source) List~LiveChannel~
    }
    class PlaylistTransport {
        <<interface>>
        +fetch(url) String
    }
    class HttpPlaylistTransport {
        -Long limit
        -HttpClient client
        +fetch(url) String
        +close()
    }
    class M3uReader {
        -Regex attribute
        -Map headerNames
        -Regex web
        -Regex geo
        +read(lines, source) List~LiveChannel~
        +rows(lines, source, emit)
        -addHeader(headers, key, value)
    }
    class AndroidPlaylist {
        -Int limit
        +parse(input) ByteArray
    }
    DesktopLive ..> LiveCatalog
    LiveCatalog ..> LiveSource : leest 0..*
    DesktopLive ..> LiveRepository
    LiveRepository ..> LiveSource : verwerkt 0..*
    LiveRepository --> PlaylistTransport
    HttpPlaylistTransport ..|> PlaylistTransport
    LiveRepository --> M3uReader
    DesktopGuideFile ..> M3uReader
    M3uReader ..> ChannelReader
    ChannelReader ..> LiveChannel
    AdBlockingWebViewClient ..> AndroidStreamProxy
    AdBlockingWebViewClient ..> AndroidPlaylist
    AndroidPlaylist ..> M3uReader
```

Windows laadt per vier bronnen op oplopende prioriteit. Het verbindingsmaximum is 5 seconden, de aanvraagduur 12 seconden en de antwoordlimiet 16 MiB. Na de eerste bruikbare groep volgt de volledige lijst. De gids ververst om de 30 minuten. LiveRepository bewaart per bron-ID en URL de laatste geldige M3U-lijst in het geheugen bij tijdelijke uitval. Xtream vereist bij elke aanvraag een geldige aanmelding. Duplicaten behouden de eerste afspeelgegevens en krijgen extra landen, sportstatus en ontbrekende metadata. De favorieten, categorie, zoekterm en selectie worden opnieuw gekoppeld.

Android en Android TV gebruiken de bestaande profielkeuze en netwerkcontroles. `AndroidPublicLiveFeed` kan op geschikte apparaten de meegeleverde openbare bronnen en sport laden als er geen persoonlijke bron of bestaande webgids van toepassing is. `CuratedGuidePublication` vergelijkt de geordende bronmetadata buiten de UI-thread; identieke verversingen bouwen de gids en videopreview niet opnieuw op. Selectie, favorieten en EPG blijven eigendom van de actieve gids. De eerste bruikbare batch, uitgebreidere batches en inhoudelijke wijzigingen worden wel gepubliceerd.

Persoonlijke bronnen, apparaten met weinig geheugen en mislukte eerste native loads behouden de bestaande WebView-route. `M3uProvider` vraagt voor geproxiede lijsten `raw=1&guide=1` aan. De WebView-worker leest de goedgekeurde respons via `AndroidPlaylist` en stuurt JSON zonder schijfcache terug; invoer en uitvoer zijn begrensd op 16 MiB. Windows gebruikt de beveiligde overdracht hieronder.

### Persoonlijke bronnen op Windows

Bij het afsluiten van de bijgewerkte Electron-app leest het hoofdproces de beveiligde instellingen via safeStorage. Profielwaarden overschrijven algemene waarden. DesktopLiveTransfer stuurt uitsluitend Live TV-velden via standaardinvoer naar Windows PowerShell voor DPAPI met CurrentUser. De opdracht gebruikt geen geheime argumenten. Alleen de versleutelde gegevens gaan naar `live-v1.dpapi`. De bibliotheek krijgt een optionele `liveTransferId`. Bij ontbrekende bronnen verdwijnt het bronbestand. Een mislukte export, afwijkend profiel of afwijkend overdrachtsnummer geeft geen persoonlijke bronnen vrij. De oorspronkelijke instellingen blijven beschikbaar voor een volgende overdracht.

```mermaid
classDiagram
    class DesktopLiveTransfer {
        +String directory
        +Function read
        +collect(owner)
        +protect(payload)
        +publish(owner)
    }
    class DesktopSources {
        -File directory
        +read(owner) List~LiveSource~
    }
    class PersonalSources {
        +read(payload, owner, transferId) List~LiveSource~
        -isWeb(value) Boolean
    }
    class XtreamClient {
        -String host
        -String user
        -String password
        +channels(transport) List~LiveChannel~
    }
    DesktopLiveTransfer ..> WindowsDPAPI : beschermt
    DesktopLibrary *-- DesktopSources
    DesktopSources ..> WindowsDPAPI : opent
    DesktopSources ..> PersonalSources
    PersonalSources ..> LiveSource
    LiveSource "1" *-- "0..1" XtreamClient
    XtreamClient --> PlaylistTransport
    XtreamClient ..> ChannelReader
```

Elke geldige import werkt `installation.active_id` bij binnen de bestaande transactie. Lijsten en favorieten behouden de eenmalige import per eigenaar. M3U krijgt prioriteit 1 en Xtream prioriteit 5. Na een geslaagde Xtream-aanmelding vraagt de client live streams op. Hij behoudt de ID `xtream_<stream_id>`, de gids-ID en de categorie en levert HLS gevolgd door TS. De gids wist de gekozen invoer en afspeellijst bij het verlaten van het scherm.

## Home, gids en speler

De Android- en Windows-host houden `LiveGuideUiState` per open gids boven de fullscreenwissel vast. De lijst behoudt index en offset als het geselecteerde kanaal zichtbaar blijft; na zappen naar een kanaal buiten beeld brengt `LiveScreen` dat kanaal bij terugkeer in beeld. De TV- en Windows-focus blijft gekoppeld aan de geselecteerde rij, niet aan de eerste rij van het scherm.

De [catalogus](CATALOG-KOTLIN.md) gebruikt de actuele categorieën uit browse.js. De renderer geeft per pagina de ID, het vertaalde label, het TMDb-pad en de filters door. De Kotlin-client controleert het pad en haalt de zichtbare rijen op. Home toont ook de geschiedenis. De detailpagina bevat cast, aanbevelingen, trailer, seizoenen en afleveringen. Bij afspelen gaat de navigatiestatus met section, query, listId, id, type, title en season mee naar de host. De app bewaart dit alleen in het geheugen.

De bibliotheek gebruikt een worker per platform. DesktopLibrary publiceert wijzigingen atomair in `library-changes.json`. AndroidLibrary stuurt de wijzigingen bij het verlaten van de catalogus via `ividsApplyLibrary` terug. De webversie verwerkt uitsluitend wijzigingen van de actieve eigenaar en de gedeelde zoektermen. De volgende import bevestigt de nieuwe inhoud.

```mermaid
classDiagram
    class LivePlayback {
        -Function guide
        +LiveChannel channel
        +LiveChannel streaming
        +Long generation
        +Boolean zapping
        -PlayerSession session
        +zap(delta)
        +back()
        +exit()
    }
    class DesktopVodHost {
        +String executable
        +Session active
        +open(window, request)
        +refresh(id, links)
        +cancel()
    }
    class VodConnection {
        -Socket socket
        -BufferedReader input
        -BufferedWriter output
        +List~Int~ bounds
        +connect() JsonObject
        +refresh() List~StreamSource~
        +send(message)
    }
    AndroidLiveGuide *-- LivePlayback
    DesktopLive *-- LivePlayback
    LivePlayback --> LiveGuide
    LivePlayback *-- LiveChannelSequence
    LivePlayback *-- LiveHudController
    LivePlayback --> PlayerSession
    LivePlaybackHost ..> LivePlayback
    LivePlayerScreen --> LiveHudController
    LivePlayerScreen --> PlayerSession
    LivePlayerScreen *-- StreamOptions : live drawer
    LivePlayback ..|> PlayerNavigation
    DesktopVodHost ..> VodConnection : lokale socket
    DesktopVod --> VodConnection
    DesktopVod --> PlayerSession
```

De bestaande resolver levert de geordende HTTP-adressen. Android gebruikt de vertrouwde brug. Windows gebruikt een lokale socket met een eenmalig sessietoken. De verzoekvelden zijn title, sources, index, manual, servers, next en accent. De speler probeert alle unieke kandidaten, met een startlimiet van 15 seconden. Bij een handmatige fout opent de serverkeuze. Na uitputting van de automatische lijst vraagt de speler nieuwe links op en kan hij de ingebouwde webspeler openen.

```mermaid
classDiagram
    class HomeScreen {
        -LazyListState scroll
        -Map rails
        -HomeTitle restore
        -HomeDestination section
        -List~CatalogRecipe~ recipes
        -Function load
        -Map cache
        -Home catalog
        -HomeLayout layout
        -HomeNavigation navigation
        +Content()
    }
    class LiveScreen {
        -LiveGuide guide
        -HomeLayout layout
        -LiveNavigation navigation
        -Color accent
        +Content(preview)
    }
    class LiveGuide {
        +List~LiveChannel~ channels
        +List~LiveChannel~ filteredChannels
        +List~LiveCategory~ categories
        +Set~String~ favorites
        +String categoryKey
        +String searchQuery
        +LiveChannel selected
        +snapshot() LiveGuideState
        +restore(state)
        +select(channel)
        +search(query)
    }
    class LiveChannel {
        +String id
        +String name
        +String url
        +String logo
        +String group
        +String tvgId
        +Map headers
        +List~String~ fallbackUrls
        +Set~String~ countries
        +Boolean isSports
        +List~LiveProgram~ programs
    }
    class PlayerSession {
        +String title
        +List~WebServer~ servers
        +Episode next
        +Int sourceCount
        -Job startup
        +String currentServer
        +String loading
        +String error
        +Menu menu
        +Int focusedServer
        +List~TrackGroup~ tracks
        +TrackKind category
        +start(video)
        +failed(reason)
        +select(index)
        +close()
    }
    class SourceSelection {
        -List~StreamSource~ sources
        -Int refreshes
        -Boolean manual
        -Attempt active
        -Boolean refreshing
        -Int remaining
        +start() PlaybackStep
        +failed(attempt, reason) PlaybackStep
        +refreshed(links) PlaybackStep
    }
    class VideoEngine {
        <<interface>>
        +Boolean isPlaying
        +play(source)
        +pause()
        +resume()
        +stop()
        +close()
    }
    HomeScreen --> HomeNavigation
    CatalogScreen ..|> HomeNavigation
    AndroidHome ..|> CatalogNavigation
    DesktopCatalog ..|> CatalogNavigation
    HomeScreen --> Home
    Home "1" *-- "0..*" HomeRow
    HomeRow "1" *-- "0..*" HomeTitle
    AndroidLiveGuide ..|> LiveNavigation
    DesktopLive ..|> LiveNavigation
    LiveScreen --> LiveNavigation
    LiveScreen --> LiveGuide
    LiveGuide "1" --> "0..*" LiveChannel
    LiveChannel "1" *-- "0..*" LiveProgram
    LivePreview --> VideoEngine
    PlayerScreen --> PlayerSession
    PlayerScreen *-- StreamOptions
    PlayerSession *-- SourceSelection
    PlayerSession --> PlayerNavigation
    AndroidPlayer ..|> PlayerNavigation
    PlayerSession --> VideoEngine
    SourceSelection --> PlaybackStep
    AndroidVideoEngine ..|> VideoEngine
    DesktopVideoEngine ..|> VideoEngine
    DesktopVideoEngine --> StreamProxy
```

| Klasse | Attributen en relaties |
|---|---|
| Home, HomeRow, HomeTitle | Home bezit featured, description, metadata, rows, accent. Elke rij bevat name en items. Een titel heeft title, image, id en type. |
| LiveCategory, LiveGuideState | Categorie bevat key, label en count. De terugkeerstatus bewaart categoryKey, searchQuery, selectedId, selectedIndex en selectedUrl. |
| LiveProgram, LivePreview | Het programma bevat title, start, end en progress. De preview bewaakt state, failure, ready, failed en generation en probeert alternatieve adressen. |
| DesktopLive, AndroidLiveGuide | Beide koppelen één profiel aan de gids en bezitten een LivePlayback. DesktopLive beheert ook het lokale bestand. AndroidLiveGuide beheert de browser, revisies en de Android-levenscyclus. |
| StreamSource, WebServer, Episode | Een afspeelbron bevat url en headers. De webserver heeft id en name. De volgende aflevering heeft season en episode. De vier uitkomsten van PlaybackStep staan in EERD §4. |
| TrackGroup, TrackOption | Een groep bevat kind en options. Iedere optie bevat kind, id, label en active. TrackKind onderscheidt kwaliteit, ondertitels en audio. AndroidVideoEngine implementeert de interface TrackSelection. |

### Gedeelde preview-status en platformoppervlak

`LivePreview` beheert de actuele aanvraag op de UI-thread. Een nieuwe selectie wacht 300 ms, probeert unieke bronnen in volgorde, en accepteert pas Playing als de engine ready meldt, speelt en de afspeelpositie werkelijk vooruitgaat. Startup krijgt 12 s en gestagneerde playback 6 s, gemeten met een monotone klok; daarna volgt een alternatief. Vervanging of verwijdering van het paneel maakt de oude generatie ongeldig. Alleen de categorie van de fout blijft over, geen stream-URL's of inloggegevens.

`LivePreviewPanel` deelt de donkere statusweergave en laadindicator. Het bestaande `LiveScreen` behoudt het 16:9-oppervlak, selectie, focus en afspeelactie. Windows gebruikt de zwarte JavaFX-/Swing-surface en toont deze wanneer playback vooruitgaat. Android behoudt Media3 en kan de speler tijdens laden gekoppeld houden. Dit ontwerp moet nog op fysieke mobiel en TV worden beoordeeld.

### Responsieve gids-layout

`LiveGuideLayoutPolicy` resolveert uit de beschikbare dp-afmetingen en `HomeLayout` vier modi: CompactPortrait, CompactLandscape, WideDesktop en WideTV. Drie kolommen worden pas gebruikt als rail, zenders en details hun minimale breedte kunnen behouden. Korte schermen krijgen een begrensd, bereikbaar previewvlak en minder EPG-rijen; TV houdt grotere bedieningsdoelen, leesbare tekst en veilige randruimte.

`LiveGuideLayoutHost` arrangeert dezelfde slots voor toolbar, categorieën, lijst en details. Verplaatsbare Compose-content voorkomt een tweede preview-engine bij een layoutwisseling. `LiveGuideUiState` bewaart de drie scrollposities buiten de viewport-indeling. `LiveScreen` behoudt het bestaande gidsdomein, focusacties, favorieten en navigatie. Werkelijke bediening en screenshots per platform blijven onderdeel van de acceptatie.

## Fysiek schema van library.db

De database bevat één installatie. De historie gebruikt de gereserveerde lijst-ID `history`. Bij het uitlezen wordt deze lijst terugvertaald naar HistoryEntry. De identiteit van elke titel bestaat uit mediasoort en ID. De kolom ordinal bewaart de zichtbare volgorde. Een zender-ID mag tijdelijk ontbreken in de huidige catalogus. Daarom verwijst favorite alleen naar de eigenaar.

```mermaid
erDiagram
    profile ||..o| installation : actief
    profile ||--o{ favorite : bewaart
    profile ||--o| guide_file : heropent
    profile ||--o| live_state : herstelt
    profile ||--o{ playlist : bezit
    playlist ||--o{ media_entry : bevat
    installation ||..o{ recent_search : deelt
    installation ||..o{ imported : registreert
```

De laatste twee relaties volgen uit het databasebestand per installatie. Voor installatiebrede zoekopdrachten gebruikt imported een lege eigenaar. De volgende SQL-definities zijn de exacte attributen, typen, primaire sleutels, vreemde sleutels en unieke combinaties.

<!-- schema:start -->
```sql
CREATE TABLE profile (
    id TEXT NOT NULL PRIMARY KEY,
    name TEXT NOT NULL,
    color TEXT
);

CREATE TABLE installation (
    singleton INTEGER NOT NULL PRIMARY KEY CHECK (singleton = 1),
    active_id TEXT NOT NULL REFERENCES profile(id),
    language TEXT NOT NULL,
    update_mode TEXT NOT NULL,
    ui_scale TEXT NOT NULL,
    delay_action INTEGER NOT NULL
);

CREATE TABLE favorite (
    profile_id TEXT NOT NULL REFERENCES profile(id),
    channel_id TEXT NOT NULL,
    PRIMARY KEY (profile_id, channel_id)
);

CREATE TABLE guide_file (
    profile_id TEXT NOT NULL PRIMARY KEY REFERENCES profile(id),
    path TEXT NOT NULL
);

CREATE TABLE playlist (
    profile_id TEXT NOT NULL REFERENCES profile(id),
    id TEXT NOT NULL,
    name TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    ordinal INTEGER NOT NULL,
    PRIMARY KEY (profile_id, id),
    UNIQUE (profile_id, ordinal)
);

CREATE TABLE media_entry (
    profile_id TEXT NOT NULL,
    playlist_id TEXT NOT NULL,
    media_type TEXT NOT NULL,
    media_id TEXT NOT NULL,
    title TEXT NOT NULL,
    name TEXT NOT NULL,
    poster TEXT,
    backdrop TEXT,
    overview TEXT,
    season INTEGER,
    episode INTEGER,
    saved_at INTEGER NOT NULL,
    ordinal INTEGER NOT NULL,
    PRIMARY KEY (profile_id, playlist_id, media_type, media_id),
    UNIQUE (profile_id, playlist_id, ordinal),
    FOREIGN KEY (profile_id, playlist_id) REFERENCES playlist(profile_id, id)
);

CREATE TABLE recent_search (
    ordinal INTEGER NOT NULL PRIMARY KEY,
    query TEXT NOT NULL
);

CREATE TABLE imported (
    owner TEXT NOT NULL,
    collection TEXT NOT NULL,
    version INTEGER NOT NULL,
    item_count INTEGER NOT NULL,
    PRIMARY KEY (owner, collection, version)
);

CREATE TABLE live_state (
    profile_id TEXT NOT NULL PRIMARY KEY REFERENCES profile(id),
    category_key TEXT NOT NULL,
    search_query TEXT NOT NULL,
    last_channel_id TEXT NOT NULL
);
```
<!-- schema:end -->
