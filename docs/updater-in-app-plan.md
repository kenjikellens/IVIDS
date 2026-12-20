# Plan voor de IVIDS-updater

De schermweergave en gedeelde updatesessie zijn geïmplementeerd in `gui/js/update-view.js`, met aansluitingen op de bestaande Settings, Router, Android- en Electron-bridges. De lokale fixtures controleren de schermnavigatie, downloadvoortgang, toestemming en versiecontrole. Een echte installatie op Android en Windows wordt nog getest bij de volgende distributiebuild.

## Interface

De updater krijgt een volwaardige schermweergave binnen de bestaande app. Vanuit Settings, via de actie om naar updates te zoeken of een versie te selecteren, wordt dezelfde updaterweergave geopend. Ook de actie bij een automatische updatemelding opent deze weergave.

- Mobiel gebruikt het scherm de beschikbare breedte en dezelfde donkere achtergrond, typografie, aanraakknoppen en vlakke rijen als You en Settings. Een terugknop in de scherminhoud brengt de gebruiker terug naar de vorige weergave.
- Desktop en TV gebruiken dezelfde gegevens met de bestaande brede layout, navigatierail en D-pad-focusstijlen.
- Bovenaan in de inhoud staan de geïnstalleerde versie, de beschikbare versie en de status. Daarna komen de release-opmerkingen, downloadvoortgang en relevante acties.
- Release-opmerkingen staan rechtstreeks in het scherm. Een extra changelogdialoog is daardoor overbodig.
- Bij een ontwikkelversie van `main` blijft de bestaande waarschuwing zichtbaar, met een expliciete installatieactie.

## Technische aanpak

1. Laat een nieuwe `UpdateView`-controller een herbruikbare DOM-weergave in de bestaande `#main-view` monteren. Gebruik de bestaande stylesheetbestanden en de bestaande `.page-title`, `.setting-item`, `.btn`, `.btn-group` en `.card`-componenten. Voeg geen apart HTML-bestand of route aan `VALID_ROUTES` toe.
2. Gebruik één `UpdateSession` voor de actieve update, versie, releasegegevens, voortgang, foutstatus en eventuele installatiebevestiging. Hierdoor blijft de downloadstatus beschikbaar als de gebruiker tijdelijk teruggaat naar de app.
3. Vervang de zichtbare Settings-updatedialoog en de globale `UpdatePrompt`-dialoog door dezelfde `UpdateView`. Behoud `Updater` voor de controle en platformselectie. Laat de bestaande callbacks in `app.js` de gedeelde sessie bijwerken, inclusief hervatten na een native toestemming.
4. Laat de bestaande router en `SpatialNav` de tijdelijke schermweergave sluiten en de vorige focus en scrollpositie herstellen. De sessie blijft bestaan tot de download of installatie is afgerond, geannuleerd of definitief mislukt.
5. Gebruik de bestaande Android- en Electron-bridges voor downloaden, bestaande bestanden herkennen en installeren. Android verifieert de pakketnaam en oorspronkelijke ondertekening zoals nu. De native Android-installatie en systeemtoestemming blijven noodzakelijke onderdelen van de installatieflow.

```mermaid
sequenceDiagram
    actor User as Gebruiker
    participant App as Settings / automatische melding
    participant View as UpdateView
    participant State as UpdateSession
    participant Check as Updater
    participant Bridge as AndroidUpdate / ElectronAPI
    User->>App: Open software-update
    App->>View: Toon updater in bestaande viewport
    View->>State: Lees versie en status
    State->>Check: Controleer beschikbare update
    Check-->>State: Release, geen update of fout
    State-->>View: Werk scherminhoud bij
    User->>View: Download en installeer
    View->>Bridge: Start geselecteerde download
    Bridge-->>State: Voortgang / validatie / installatiestatus
    State-->>View: Werk voortgang en acties bij
    User->>View: Terug
    View->>App: Herstel vorige inhoud en focus
```

## Statussen en acties

| Status | Inhoud en actie |
| --- | --- |
| Controleren | Huidige versie, loader en status |
| Up-to-date | Geïnstalleerde versie en optie opnieuw controleren |
| Update beschikbaar | Beschikbare versie, release-opmerkingen en installatieknop |
| Downloaden | Voortgangsbalk, percentage en status |
| Klaar voor installatie | Installatieknop met platformstatus |
| Toestemming vereist | Uitleg over Android-systeemtoestemming en optie om opnieuw te proberen |
| Mislukt | Concrete fout, opnieuw proberen en teruggaan |

## Verificatie

- Test handmatige en automatische updatecontrole, selectie van releases en `main`, offline gedrag, mislukte of onderbroken downloads, hervatten en terugnavigeren.
- Controleer dat de UI dezelfde bestaande vertalingen gebruikt en ontbrekende teksten in alle ondersteunde talen worden aangevuld.
- Test mobiele portret- en landschapsweergave, desktop en TV-bediening met D-pad.
- Test op Android een update over een eerder geïnstalleerde APK met dezelfde ondertekeningssleutel, en op Windows de bestaande EXE-updateflow.
