# NFD Files & Gallery

Dateimanager für Android 11+ und GrapheneOS, mit eingebauten Viewern. Keine Internet-Berechtigung, keine Google-Dienste, kein Tracking.

**Stand:** 0.10, frühe Testversion. Teste sie zuerst mit Dateien, von denen du eine Kopie hast.

- App-Icon in 16 Farben, wählbar in den Einstellungen
- Kopieren, Verschieben, Umbenennen, Suchen, Teilen, Papierkorb, ZIP packen und entpacken
- Aus anderen Apps speichern: dort auf Teilen tippen, "Save to NFD Files" wählen und den Ordner aussuchen
- Liste oder Raster, Favoriten, zuletzt geöffnet, SD-Karten
- Viewer für Bilder, PDF, Word (.docx, bei .doc nur der Text), Text (mit Bearbeiten) und Markdown
- Galerie mit Zeitleiste, Alben, Favoriten und Filtern, eigenes Icon "NFD Gallery" (abschaltbar)
- Videoplayer mit Zoom, nach unten wischen schließt die Ansicht
- Alben anlegen, umbenennen und Fotos hinein verschieben oder kopieren
- Bilder bearbeiten: drehen, zuschneiden, malen, Formen, Text, verpixeln, Helligkeit und Farben
- Speicheranalyse und Suche nach doppelten Dateien (Vergleich des ganzen Inhalts)
- Mehrere Dateien auswählen: halten und ziehen
- Versteckter Ordner mit Fingerabdruck oder PIN des Handys
- Tresor mit eigenem Passwort und Fingerabdruck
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
- Gespeicherte Drehungen ändern die Datei selbst. Immich erkennt sie dadurch als neues Bild und lädt sie noch einmal hoch.
  Die alte Fassung bleibt auf dem Server, bis man sie dort löscht.
- Beim Bearbeiten mit "Replace photo" kommt das Original in den Papierkorb von Android.

## Alben

Ein Album ist ein Ordner in `Pictures`. Andere Apps sehen es genauso, und es bleibt nach einer Neuinstallation.
Immich sichert nur die Ordner, die dort für die Sicherung ausgewählt sind. Neue Alben muss man dort einmal dazunehmen.

## Datum in der Galerie

Reihenfolge: Aufnahmedatum von Android, dann Datum im Dateinamen, dann Aufnahmedatum in der Datei, zuletzt das Änderungsdatum.

## Versteckter Ordner oder Tresor?

| | Versteckter Ordner | Tresor |
|---|---|---|
| Öffnen | Fingerabdruck oder PIN des Handys | eigenes Passwort, wahlweise Fingerabdruck |
| Schutz, wenn jemand die PIN kennt | nein | ja |
| App deinstalliert oder Handy zurückgesetzt | Dateien weg | bleibt bei Deinstallation, sicherbar per USB |
| Passwort vergessen | kann nicht passieren | Dateien weg |

Der versteckte Ordner liegt im privaten Speicher der App. Andere Apps und ein Computer per USB sehen ihn nicht.

## Tresor

- Dateien liegen verschlüsselt in `.NFDVault` im internen Speicher (AES-256-GCM, Schlüssel aus dem Passwort per PBKDF2-HMAC-SHA256).
  Aufbau: siehe `core/VaultFormat.kt`.
- **Passwort vergessen heißt: Dateien weg.** Der Fingerabdruck ist nur eine Abkürzung und endet, sobald sich die Fingerabdrücke ändern.
- Das Original wird erst gelöscht, wenn die verschlüsselte Fassung zurückgelesen wurde und übereinstimmt.
- Der Ordner `.NFDVault` übersteht eine Neuinstallation. Für eine Sicherung den ganzen Ordner kopieren.
- Grenzen: Gelöschte Originale lassen sich mit Spezialwerkzeug eventuell noch finden. Kopien auf Immich oder in Backups bleiben lesbar.
  Andere Apps mit Zugriff auf alle Dateien können den Tresor nicht lesen, aber löschen.

## Wo was steht

- `core/`: Dateilogik ohne Android, mit Tests
- `data/`: Speicher, Papierkorb, Hintergrunddienst
- `ui/`: Dateimanager
- `viewer/`: Bilder, PDF, Text, Markdown
- `app.properties`: Name, ID, Version, erlaubte Berechtigungen
