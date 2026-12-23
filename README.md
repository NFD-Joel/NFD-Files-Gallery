# NFD Files & Gallery

Dateimanager für Android 11+ und GrapheneOS, mit eingebauten Viewern. Keine Internet-Berechtigung, keine Google-Dienste, kein Tracking.

**Stand:** 0.3, frühe Testversion. Teste sie zuerst mit Dateien, von denen du eine Kopie hast.

- Kopieren, Verschieben, Umbenennen, Suchen, Teilen, Papierkorb, ZIP packen und entpacken
- Liste oder Raster, Favoriten, zuletzt geöffnet, SD-Karten
- Viewer für Bilder, PDF, Text (mit Bearbeiten) und Markdown
- Galerie mit Zeitleiste, Alben, Favoriten und Filtern, eigenes Icon "NFD Gallery" (abschaltbar)
- Videoplayer
- Audioplayer, läuft im Hintergrund weiter
- APK-Infos mit Berechtigungen und Signaturvergleich, Installation über Android
- Auswählbar als Standard-App unter Settings > Set as default

## Installieren und aktualisieren

In [Obtainium](https://github.com/ImranR98/Obtainium) "Add App" wählen und diese Adresse eintragen:

```
https://github.com/NFD-Joel/NFD-Files-Gallery
```

## GrapheneOS

- Beim ersten Start "Zugriff auf alle Dateien" erlauben. **Keine Storage Scopes** für diese App verwenden, sonst wirken die Ordner leer.
- Sensoren dürfen gesperrt bleiben.

## GCam

Damit sich das letzte Foto aus GCam hier öffnet, den
[Gcam Services Provider](https://github.com/lukaspieper/Gcam-Services-Provider) in der Variante *photosonly* installieren und
NFD Gallery als Standard für JPEG-Fotos wählen. Google Photos darf nicht installiert sein.

## Immich

- Fotos und Videos landen im Papierkorb von Android, nicht in einem eigenen. Andere Apps sehen sie dann als gelöscht.
- Wird ein ganzer Ordner gelöscht, kommt er am Stück in den Papierkorb der App.
- Originale werden nie verändert. Gedrehte Bilder entstehen als Kopie.

## Datum in der Galerie

Reihenfolge: Aufnahmedatum von Android, dann Datum im Dateinamen, dann Aufnahmedatum in der Datei, zuletzt das Änderungsdatum.

## Geplant

0.4 Speicheranalyse, Duplikate, Zuschneiden. 0.5 Tresor.

## Wo was steht

- `core/`: Dateilogik ohne Android, mit Tests
- `data/`: Speicher, Papierkorb, Hintergrunddienst
- `ui/`: Dateimanager
- `viewer/`: Bilder, PDF, Text, Markdown
- `app.properties`: Name, ID, Version, erlaubte Berechtigungen
