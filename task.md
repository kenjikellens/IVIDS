# IVIDS: open taken

**Doel:** bouw de bestaande werkende webapp opnieuw in Kotlin. De webversie is de functionele referentie, inclusief bestaande gegevensbronnen, filters, bronkeuze, speler, profielen en navigatie. Gebruik de echte hoofdapp; geen aparte proefapps, fictieve aanbieders of nieuwe testprofielen. Verbeter prestaties en UI waar dat geen functionaliteit kost. Werk uitsluitend met de bestaande, toegestane gegevensbronnen en gebruikersconfiguratie.

Huidige lokale release: 0.6.18 / Android-code 142. Echte providerpariteit is nog niet aangetoond; eerdere synthetische proeven zijn daarvoor geen bewijs.

## P0 — Kernfunctionaliteit gelijk aan web

- [ ] **Live TV:** kopieer de bestaande SourceManager-semantiek (M3U/Xtream, bronvolgorde, normalisatie, deduplicatie, caching, header-/fallbackgedrag, sport, EPG en verversen) naar de Kotlin-domeinlaag. Gebruik één gezaghebbende catalogus, behoud de gekozen bron en de bestaande werkende afspeelroute. Verifieer echte zenders, preview, fullscreen, zappen, EPG, favorieten, fout/herstel en Back in de gewone app. Geen nieuwe bronnen zoeken.
- [ ] **Films en series:** sluit Home, zoeken, filters, details, seizoenen/afleveringen, handmatige en automatische bronkeuze, bronverversing, hervatten en geschiedenis aan op dezelfde werkende webfunctionaliteit. Gebruik echte catalogusdata; behoud resultaatvolgorde, certificering, paginering, bronfallback en huidige configuratie. Controleer echt afspelen via de bestaande toegestane bron, zonder fictieve resultaten.
- [ ] **Speler:** behoud bestaande HLS/proxy/headers en embedded spelers; gebruik de juiste decoder voor het formaat en keer bij fouten terug naar dezelfde geselecteerde bron. Kotlin blijft eigenaar van native UI, selectie, sessie en navigatie. Tijdelijke compatibiliteitsbrug is geen voltooide Kotlin-implementatie. Geen automatische bronwissel die webgedrag verandert.
- [ ] **Bibliotheek:** alle afspeellijstacties, herschikken, favorieten en geschiedenis moeten hetzelfde werken als de webapp, met dezelfde getypeerde media-ID's en profielgebonden duurzame opslag. Controleer direct afspelen en focus/scrollherstel.

## P1 — UI, performance en volledige platformpariteit

- [ ] Vergelijk de echte web- en Kotlin-app naast elkaar; maak Windows, Android en TV logisch en responsief met overeenkomstige schermen, acties, instellingen, hover/click, touch, D-pad en Back. Verbeter alleen waar gebruikers er baat bij hebben; geen inactieve of willekeurige bediening.
- [ ] Optimaliseer starten, navigeren, catalogus laden, hertekenen, bronverversing en video/EPG-geheugen. Meet werkelijke tijd/frametijd/geheugengebruik en behoud dezelfde zichtbare resultaten; ruim oudere dubbele of ongebruikte implementaties op na verificatie.
- [ ] Verifieer Live TV op Windows en Android/TV, inclusief echte HLS, volledige Stream Options, juiste geluid-/ondertitelbediening indien ondersteund, remote focus, hervatten en vrijgave; niet doen alsof emulatorbewijzen fysieke apparaten bewijzen.
- [ ] Verifieer zoekfilters, catalogusranking, echte posters, lijstmutaties en selectie-/focusherstel in de gewone app. Behoud duidelijke laad-, leeg- en foutstatussen, ook bij verder pagineren.

## P2 — Accounts, architectuur en distributie

- [ ] Behoud bestaande profiel-/account-/instellingssemantiek (taal, accent, databesparing, display, inhoudsvoorkeuren en providers) inclusief herstart en profielwissel. Voltooi conflictveilige bibliotheek-/historie-/instellingssync via de bestaande gemachtigde backend; geen live transport zonder backendbeveiligingscontrole.
- [ ] Controleer werkelijke registratie/aanmelding en Firebase-regels met toegestane gegevens; houd historische geheimen buiten logs en releases.
- [ ] Onafhankelijke OOP-/performance-review: één verantwoordelijkheid per component, gedeelde domeinservices, geen dubbele catalogi of schrijvers. Werk automatisch gegenereerd werkelijk EERD bij; onderscheid Kotlin en resterende webmodules eerlijk.
- [ ] Eén geïntegreerde release (gewone IVIDS.exe en getekende IVIDS.apk), updateversie en architectuurdocumentatie. Verifieer echte normale applicatie en upgrades met behoud van gebruikersgegevens; vorige werkende release behouden voor rollback. Geen aparte proefrelease of nieuwe testapp.

**Acceptatie:** een taak is pas klaar als de daadwerkelijke Kotlin-functionaliteit in de normale app is vergeleken met de bestaande werkende webapp. Synthetische gegevens, broncodecontrole en geautomatiseerde tests alleen zijn niet voldoende. Rapporteer zichtbare verschillen en gemeten prestaties; benoem alles wat nog niet echt is geverifieerd.
