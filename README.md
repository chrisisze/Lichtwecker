# Lichtwecker

## Aufs Handy installieren

**[Lichtwecker.apk herunterladen](https://github.com/chrisisze/Lichtwecker/releases/latest/download/Lichtwecker.apk)** (immer die neueste Version)

1. Den Link oben auf dem Handy öffnen (bei GitHub angemeldet, das Repo ist privat).
2. Die heruntergeladene Datei antippen und „Installieren“ wählen. Fragt Android, ob der Browser Apps installieren darf: erlauben.
3. Läuft noch der alte Stufenwecker, den vorher deinstallieren (andere Signatur).

Android-Wecker mit Lichtwecker: Philips-Hue-Lampen simulieren vor der Weckzeit einen Sonnenaufgang, dann klingelt
das Handy und wird langsam lauter. Neu: die Tado-Heizung (ältere Generation, V3+) startet vor dem Klingeln und heizt
den gewählten Raum vor.

Früher hieß die App „Stufenwecker“. Der Quellcode wurde im Dezember 2026 aus der installierten Version 1.3 (APK) zurückgewonnen und neu aufgeschrieben;
Verhalten, Texte und Speicherformat entsprechen der alten App.

## Aufbau

- `data/` Wecker und Einstellungen (JSON in geräteverschlüsselten SharedPreferences `stufenwecker`)
- `schedule/` Planung (`Planner`), genaue Alarme (`Scheduler`: Platz 0 Sonnenaufgang, 1 Heizung, 2 Klingeln, 3 Schlummern), Receiver
- `service/` `WakeService` im Vordergrund: Sonnenaufgang, Klingeln, Schlummern, automatisches Ende
- `hue/` Hue-Bridge (CLIP v2, festgenageltes Zertifikat), mDNS-Suche, Verlauf des Sonnenaufgangs
- `tado/` Tado: Anmeldung per Gerätecode, Raumliste, Zieltemperatur mit Timer (danach gilt wieder der Tado-Zeitplan)
- `ui/` Compose-Oberfläche, Vollbild-Wecker, Widget „Licht an/aus“

## Tado

- Anmeldung nur per Gerätecode (Tado verlangt das seit 2025); das Refresh-Token dreht sich und wird sofort gespeichert.
- Ohne Auto-Assist erlaubt Tado rund 100 Anfragen am Tag. Ein Vorheizen braucht eine, mit Token-Erneuerung zwei.
- Zur eingestellten Zeit vor dem Wecker setzt die App für den gewählten Raum eine Zieltemperatur mit Timer.

## Bauen

GitHub Actions baut bei jedem Push (`.github/workflows/android.yml`) und legt die signierte APK als Artefakt ab.
Nötige Geheimnisse: `LICHTWECKER_KEYSTORE_BASE64`, `LICHTWECKER_KEYSTORE_PASSWORD`.
