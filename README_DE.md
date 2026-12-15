<div align="center">
  <img src="app/src/main/res/drawable-nodpi/ic_mindstop_ginkgo_emblem.png" alt="MindStop Ginkgo-Sanduhr" width="128" />
  <h1>MindStop (知止)</h1>
  <p>Technik nutzen, die eigene Zeit im Griff behalten und Platz für den Alltag schaffen.</p>
  <p><a href="README.md">简体中文</a> · <a href="README_EN.md">English</a> · Deutsch · <a href="https://github.com/roclee2692/mindstop-android/releases/latest">APK herunterladen</a> · <a href="docs/mindstop/BUILD_AND_INSTALL.md">Build-Anleitung (中文)</a></p>
</div>

## Überblick

MindStop ist eine kostenlose Open-Source-App für Android. Sie hilft dir, Apps bewusster zu öffnen, abends rechtzeitig aufzuhören, morgens in Gang zu kommen und spontane Käufe zu überdenken. Die Kernfunktionen sind offline nutzbar.

## Funktionen in v0.3.0

- **Bildschirmzeit und Fokus:** Begrenze die Nutzungszeit einzelner Apps oder ganzer Gruppen. Vor dem Öffnen einer betreuten App kannst du Zweck und Dauer festlegen. Lernzeit lässt sich getrennt erfassen. Bei Bedarf kannst du eine Pause einlegen oder Zeit durch Aufgaben verlängern. Fortschritte erscheinen im Ginkgo-Garten; Nutzungsstatistiken lassen sich als CSV exportieren.
- **Abendroutine:** Plane getrennte Schlafzeiten für Arbeits- und freie Tage und lege fest, welche Apps abends verfügbar bleiben. Die App zeigt den geplanten Zeitraum fürs Schlafen an; sie misst nicht, wie lange du tatsächlich schläfst.
- **Wecker und Morgenroutine:** Neben Weckzeiten und Klingeltönen bietet die App optional Aufgaben zum Ausschalten des Weckers und eine 15-minütige Morgenroutine gegen das Wiedereinschlafen.
- **Bewusst einkaufen:** Vergleiche Grundpreise auf vergleichbarer Mengenbasis, lege spontane Käufe auf eine 24-Stunden-Warteliste und erfasse tatsächliche Ausgaben und Erstattungen. Wenn eine Einkaufs-App Klartext teilt, versucht MindStop daraus einen Titel und den ersten HTTP(S)-Link zu übernehmen. Preis und Details trägst du im Dialog selbst ein, bevor du den Eintrag in der Kandidaten- oder Warteliste speicherst.

## Download und Einrichtung

Das [öffentliche APK v0.3.0 samt SHA-256-Prüfsumme](https://github.com/roclee2692/mindstop-android/releases/tag/v0.3.0) ist für Android 8.0 (API 26) oder neuer bestimmt. Folge nach der Installation der Einführung: Für die App-Kontrolle ist der Bedienungshilfedienst erforderlich. Je nach Gerät und genutzten Funktionen können Einblendungen, Hintergrundbetrieb oder die Berechtigung für exakte Alarme relevant sein. Auf Xiaomi/Redmi mit HyperOS können weitere Freigaben nötig sein. Hinweise enthält die [Build- und Installationsanleitung auf Chinesisch](docs/mindstop/BUILD_AND_INSTALL.md).

**Download prüfen (v0.3.0):** Die [beigefügte Prüfsummendatei](https://github.com/roclee2692/mindstop-android/releases/download/v0.3.0/MindStop-v0.3.0-universal.apk.sha256) weicht von der SHA-256-Angabe im Veröffentlichungstext ab. Prüfe das APK anhand der Datei und installiere es nicht, wenn die Prüfung fehlschlägt. Eine passende Prüfsumme belegt weder die Identität des Signierers noch das Verhalten auf dem Gerät.

**Wecker testen:** Ein Testalarm beweist nicht, dass ein regulärer Alarm eingeplant ist. Nutze zum Testen einen separaten Wecker: Beim selben Wecker kann ein Testalarm die ausstehende Schlummerfunktion ersetzen. Aktiviere benötigte Wecker nach erneuter Freigabe exakter Alarme wieder und prüfe einen regulären Termin separat.


`main` enthält Änderungen nach diesem Release, etwa Korrekturen am Schlafenszeit-Countdown und bei der Erfassung von Testalarmen. Der [CI-Lauf](https://github.com/roclee2692/mindstop-android/actions/runs/47033517653) für `4fa81a4` bestand gezielte JVM-Tests und baute ein Debug-APK. Er belegt keinen Test des öffentlichen APKs oder des Verhaltens auf einem Gerät.

## Lokale Daten, Sicherungen und Export

Die App speichert Regeln und Nutzungsdaten lokal. Im Hauptmanifest des Quellcodes ist `android.permission.INTERNET` nicht ausdrücklich deklariert. Das ist keine unabhängige Prüfung des veröffentlichten APKs. Android-Systembackups sind im Quellcode zugelassen; ob und was gesichert wird, hängt vom Gerät, Betriebssystem und den Einstellungen ab.

Eine manuelle JSON-Sicherung exportiert übertragbare App-Einstellungen; sie lässt sich während der Ersteinrichtung wiederherstellen. Datenbankdateien und Geräteberechtigungen sind nicht enthalten. Der CSV-Export der Statistiken ist davon getrennt.

## Lizenz und Danksagung

- Entwickler: Raelon Veritas Lee ([@roclee2692](https://github.com/roclee2692)).
- Quellcode: [GNU GPL v3.0](LICENSE). Die bestehenden Hinweise zur Weitergabe und zur Nutzung von Marke und Grafiken stehen im [chinesischen Original](README.md) und im [englischen README](README_EN.md).
- MindStop basiert auf [Curbox Android](https://github.com/curbox-app/curbox-android), früher Digipaws. Das Projekt nennt [PriceGrab](https://github.com/mablanco/pricegrab), Upupup, Fossify Clock, NFC Alarm Clock und Loop Habit Tracker als weitere Quellen und Inspiration. Siehe [NOTICE.md](NOTICE.md) und [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
