# Kotlin-catalogus

## Webpariteit die al in de route zit

Bij terugkeer uit de speler bewaart `CatalogResumeState` de lijst-ID onafhankelijk van een geopende titeldetailpagina. De oorspronkelijke bridgevelden blijven gelijk. `CatalogSearchPage` houdt de paginering van de server apart van de titels die na lokale filtering zichtbaar zijn; ook na een lege gefilterde pagina kan de gebruiker verder zoeken.

- [Sidebar](../app/src/main/assets/main/gui/components/sidebar/sidebar.html) en [mobiele styling](../app/src/main/assets/main/gui/css/global-mobile.css): Home, Movies, Series, Search en You op staande telefoons. You opent net als in web de bibliotheek, niet de afzonderlijke Account. Dezelfde Kotlin-navigatie blijft zichtbaar op details, zoeken, You en instellingen. De compacte landschapsrail uit de eerdere overdracht blijft behouden totdat de weergaven naast elkaar zijn beoordeeld.
- [You en afspeellijsten](../app/src/main/assets/main/gui/pages/playlists.html): profielstrook met Settings, twee kolommen op telefoon, 16:9-kaarten, de geschiedenis horizontaal over de volledige breedte, en dezelfde standaard van één cover of vier afbeeldingen. Een secundaire Live TV-snelkoppeling behoudt de bereikbaarheid op een staande telefoon zonder zesde tab. De backend bewaart verplaatsen omhoog/omlaag en verwijderen per eigenaar.
- [Telefooninstellingen](../app/src/main/assets/main/gui/pages/settings.html): de negen ingangen staan in dezelfde volgorde; iedere ingang opent de echte bestaande modal of categorie. Inlog-, verificatie-, geavanceerde instellingen- en ingebedde afspeelroutes houden hun bestaande eigenaar. Afmelden vanuit Kotlin gebruikt diezelfde accountactie en weigert een inmiddels gewijzigd profiel.

Dit zijn vergeleken bronregels en routecontracten, geen bewijs dat de pixels identiek zijn. Nog te vergelijken: gelijke inhoud, afmetingen, focus en dialogen op telefoon (portret/landschap), TV en Windows. Geen iOS-doel in deze checkout.

De gedeelde catalogus leest de bestaande TMDb-configuratie uit `logic/api.js` en `logic/constants.js`. De desktopbuild verpakt beide modules en de bestaande taalbestanden. Android gebruikt de meegeleverde assets. De service leest alleen de benodigde tekstwaarden en voert geen JavaScript uit. De API-sleutel wordt uitsluitend aan de catalogusaanvraag toegevoegd.

```mermaid
classDiagram
    class CatalogService {
        -String key
        -String base
        -String images
        -String locale
        -Boolean includeAdult
        -JsonObject translations
        -String accent
        -JsonObject pages
        +recipes(section) List~CatalogRecipe~
        +category(recipe, section) HomeRow
        +featured(section) Home
        -HttpClient client
        +home() Home
        +browse(type, page) List~HomeTitle~
        +search(query, page) List~HomeTitle~
        ~search(query, page, filters) CatalogSearchPage
        +details(item) CatalogDetails
        +episodes(item, season) List~CatalogEpisode~
        +close()
    }
    class Home {
        +HomeTitle featured
        +String description
        +String metadata
        +String accent
        +List~HomeRow~ rows
    }
    class HomeRow {
        +String name
        +List~HomeTitle~ items
    }
    class HomeTitle {
        +String id
        +String type
        +String title
        +String image
    }
    class CatalogDetails {
        +HomeTitle title
        +String description
        +String metadata
        +List~Int~ seasons
        +String poster
        +String backdrop
        +List~String~ cast
        +List~HomeTitle~ recommendations
        +String trailer
    }
    class CatalogRecipe {
        +String id
        +String name
        +String path
        +Map filters
    }
    class CatalogScreen {
        -CatalogService service
        -HomeLayout layout
        -CatalogNavigation navigation
        -CatalogLibrary library
        -CatalogProfile profile
        -String listId
        -HomeTitle adding
        -Playlist editing
        -Playlist deleting
        -Boolean busy
        -Boolean writeError
        -LazyListState detailsScroll
        -LazyListState episodeScroll
        -Pair lastBrowse
        -JsonObject strings
        -Map catalogs
        -Map cache
        -Map screens
        -HomeDestination section
        -HomeTitle selected
        -Int season
        -String query
        -SearchFilters filters
        -Boolean filtering
        -Int retry
        -Boolean failed
        -List~HomeTitle~ results
        -Int page
        -Boolean more
        -Boolean loading
        -LazyGridState grid
        -Map railScroll
        -HomeTitle restore
        -CatalogDetails details
        -List~CatalogEpisode~ episodes
        +back()
        +open(destination)
        +returnState() JsonObject
    }
    class CatalogLibrary {
        +Function now
        -Function access
        +profile() CatalogProfile
        +update(owner, list, delete) CatalogProfile
    }
    class SearchFilters {
        +Set~String~ types
        +Set~Int~ genres
        +String year
        +String country
        +String certification
        +String sort
        +parameters(type) Map
        +accepts(row) Boolean
    }
    class SearchOptions {
        +Map genres
        +Map countries
        +List~String~ ratings
    }
    class SearchDialog {
        -CatalogService service
        -Function label
        +Content(initial, apply, close)
    }
    class CatalogResumeState {
        +HomeDestination section
        +String query
        +String listId
        +HomeTitle title
        +Int season
        +encode() JsonObject
    }
    class CatalogSearchPage {
        +List~HomeTitle~ items
        +Boolean hasMore
    }
    CatalogScreen ..> CatalogResumeState : returns and restores
    CatalogResumeState "1" --> "0..1" HomeTitle : selected
    CatalogService ..> CatalogSearchPage : returns
    CatalogSearchPage "1" --> "0..*" HomeTitle : items
    CatalogScreen --> SearchFilters
    CatalogScreen ..> SearchDialog
    SearchDialog --> CatalogService
    CatalogService ..> SearchOptions
    SearchDialog ..> SearchFilters
    class CatalogProfile {
        +String id
        +List~Playlist~ playlists
        +List~HistoryEntry~ history
        +List~String~ recentSearches
        +List~String~ recentSearches
    }
    class CatalogEpisode {
        +Int number
        +String title
        +String description
        +String image
    }
    CatalogService ..> Home
    CatalogService ..> CatalogRecipe
    CatalogScreen --> CatalogService
    CatalogScreen --> CatalogNavigation
    CatalogScreen --> CatalogLibrary
    CatalogScreen --> HomeScreen
    CatalogLibrary --> LibraryStore
    CatalogLibrary ..> CatalogProfile
    CatalogProfile "1" --> "0..*" Playlist
    CatalogProfile "1" --> "0..*" HistoryEntry
    CatalogDetails --> "0..*" HomeTitle : aanbevelingen
    CatalogService ..> CatalogDetails
    CatalogService ..> CatalogEpisode
    Home --> HomeTitle : uitgelicht
    Home *-- "0..*" HomeRow
    HomeRow --> "1..*" HomeTitle
    CatalogDetails --> HomeTitle
    CatalogDetails ..> CatalogEpisode : per seizoen
```

De combinatie van mediatype en TMDb-ID identificeert een titel. Seizoenen zijn genummerd vanaf nul voor specials. Afleveringen horen bij de gekozen serie en het gekozen seizoen. De service haalt de weektrends, populaire titels en hoogst gewaardeerde films en series parallel op. Een lege of mislukte rij wordt weggelaten. Bij een volledig lege catalogus krijgt de aanroeper een fout. Zoekresultaten sluiten personen uit en volgen het profiel voor volwassen inhoud. De aanroeper beheert de levensduur van de service en de paginering.
