# home-kiosk

Launcher de Android que convierte la tablet (Redmi Pad 2, Android 16) en el
panel de la casa.

## Qué hace

- **Panel**: muestra el dashboard de Home Assistant a pantalla completa en un
  WebView (por defecto `http://homeassistant.local:8123`; se cambia en los
  ajustes). Si no carga, reintenta cada 15 s.
- **Apps**: botón flotante semitransparente (abajo a la derecha; se puede
  arrastrar y recuerda el sitio). Un toque abre desde abajo un panel con
  mosaicos cuadrados al estilo de las tarjetas de Home Assistant (por defecto
  Home Assistant y Reolink). El panel crece en altura con cada fila de apps;
  solo se desplaza si ya no cabe en la pantalla. Abajo, siempre a la vista,
  una barra con **Añadir** y **Ajustes**.
  - **Añadir**: añade una app instalada o un enlace web.
  - **Editar**: pulsación larga en un mosaico para moverlo o quitarlo. Con PIN
    puesto, editar el panel también lo pide.
  - **Enlaces web**: se abren dentro del kiosko; aparece el mosaico «Inicio»
    para volver al dashboard, y al atenuarse vuelve solo. El icono se toma de
    la propia web (manifiesto, `apple-touch-icon` o favicon). Pulsación larga →
    «Añadir al escritorio» crea un acceso directo en el launcher que abre la web
    dentro del kiosko (en MIUI necesita el permiso «Accesos directos de la
    Pantalla de inicio» de Kiosko casa).
  - **Accesos directos**: el kiosko acepta los «Añadir a pantalla de inicio»
    de otras apps (un panel de HA, una cámara, una web desde el navegador).
    Android solo los envía, y solo deja abrirlos, a la pantalla de inicio por
    defecto.
  - **Apps nuevas**: al volver al kiosko, pregunta si añadir al panel las apps
    instaladas desde la última vez.
- **Volver al kiosko desde otras apps**: mientras se usa otra app (Brave, la
  de las cámaras…) queda un botón flotante con una casa; se puede arrastrar y
  recuerda el sitio. Un toque vuelve al kiosko, y desde su panel se vuelve a la
  otra app donde estaba. Necesita el permiso «Mostrar sobre otras apps» (botón
  en los ajustes, o `adb shell appops set dev.homekiosk SYSTEM_ALERT_WINDOW allow`)
  y deja una notificación fija mínima.
- **Presencia**: mientras está **enchufada**, la cámara frontal detecta
  movimiento comparando fotogramas a baja resolución (nada se guarda ni sale de
  la tablet). Los cambios de luz de toda la imagen (autoexposición, una lámpara,
  la propia pantalla al atenuarse) se descuentan y no cuentan como presencia.
  Sin movimiento ni toques durante N segundos, la pantalla se atenúa al
  porcentaje elegido de su brillo normal, o se apaga (0 % = brillo 0 + capa
  negra). Con movimiento o un toque, vuelve. El primer toque solo despierta; no
  pulsa nada del panel.
- **Reloj en reposo** (opcional, en los ajustes): enchufada, en vez de atenuar
  el panel queda solo un reloj digital o analógico con la fecha, sobre negro y
  con el brillo elegido (absoluto, para que siempre se lea). Al moverse delante
  de la tablet el brillo sube 40 puntos durante 10 s; un toque vuelve al panel.
  Con batería se atenúa como siempre.
- **Con batería**: cámara apagada. Se atenúa igual tras N segundos sin toques
  y después Android apaga la pantalla como siempre.
- **Ajustes**: botón «Ajustes» de la barra inferior del panel, con un toque. Se
  puede proteger con PIN. Tienen una prueba en directo de la sensibilidad: al
  moverse delante de la tablet se pone en verde y muestra cuántas celdas de la
  imagen cambian y cuántas hacen falta. «Reiniciar el kiosko» cierra la app y
  la abre de nuevo (dashboard recargado), por si se queda bloqueada.
- **Salir del kiosko**: solo desde los ajustes. «Abrir el launcher clásico»
  abre el de Xiaomi; el gesto de inicio o el botón flotante vuelven al kiosko.
- **Bloqueo de gestos** (opcional, ver abajo): con la app como propietaria del
  dispositivo, deslizar desde abajo ya no saca del kiosko ni abre recientes, y
  solo se pueden abrir las apps del panel.
- **Widgets de escritorio** para el launcher, con el texto ajustado al tamaño
  del widget. Son dos porque el launcher de Xiaomi no pasa de 4 columnas:
  - **Hora** (4×2): hora y fecha.
  - **Temperatura** (2×2): la de Home Assistant y el estado del cielo.
    Necesita un token de larga duración de HA en los ajustes; la entidad puede
    ser un `weather.*` (por defecto la primera que haya) o un `sensor.*` de
    temperatura. Se actualiza cada 15 minutos y al guardar los ajustes. Sin
    token, tocarlo abre los ajustes.

Android no deja usar la cámara con la pantalla apagada de verdad, por eso
"apagar" es retroiluminación a 0 con la ventana activa. Android muestra el
punto verde de cámara en uso mientras está enchufada.

## Compilar e instalar (desde WSL)

Requisitos: JDK 17+, Android SDK en `~/Android/Sdk` (platform 35,
build-tools 35) y `local.properties` con `sdk.dir`.

```bash
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant dev.homekiosk android.permission.CAMERA
adb shell appops set dev.homekiosk SYSTEM_ALERT_WINDOW allow
```

`adb` en WSL es un alias al `adb.exe` de Windows; con él, la ruta del APK hay
que pasarla en formato Windows (`wslpath -w`).

Para que sea la pantalla de inicio: Ajustes del kiosko → *Elegir pantalla de
inicio*, o:

```bash
adb shell cmd package set-home-activity dev.homekiosk/.KioskActivity
```

Para volver al launcher de Xiaomi:

```bash
adb shell cmd package set-home-activity com.miui.home/.launcher.Launcher
```

### Bloqueo de gestos (modo kiosko de Android)

Sin esto, el kiosko es un launcher normal: el gesto de inicio vuelve a él, pero
el de recientes y las notificaciones siguen funcionando. Para quitarlos, la app
tiene que ser **propietaria del dispositivo**. Android solo lo permite si en la
tablet **no hay ninguna cuenta** (Google, Xiaomi…): hay que quitarlas antes en
Ajustes → Cuentas.

```bash
adb shell dpm set-device-owner dev.homekiosk/.KioskAdminReceiver
```

Al volver al kiosko entra solo en modo bloqueado: sin gestos de inicio ni
recientes, sin notificaciones, y solo se abren las apps del panel (el menú de
apagado sigue). Los ajustes del kiosko lo quitan un momento para abrir el
launcher clásico o los ajustes de Android, y **«Quitar el bloqueo de gestos para
siempre»** deja de ser propietaria (después se pueden volver a añadir cuentas).

## Estructura

| Fichero | Qué hace |
|---|---|
| `KioskActivity.kt` | Dashboard, botón flotante y panel de apps, estado de carga, atenuación y reloj en reposo |
| `AnalogClockView.kt` | Reloj analógico del reposo |
| `MotionAnalyzer.kt` | Detección de movimiento por diferencia de luminancia en una rejilla 16×12, descontando el cambio de luz global |
| `MotionCamera.kt` | Cámara frontal a baja resolución para el detector (kiosko y prueba de los ajustes) |
| `KioskLock.kt` | Modo kiosko de Android (lock task) si la app es propietaria del dispositivo |
| `ReturnBubbleService.kt` | Botón flotante sobre otras apps para volver al kiosko |
| `KioskApp.kt` | Sabe si hay alguna pantalla del kiosko a la vista, para enseñar u ocultar ese botón |
| `KioskConfig.kt` | Ajustes en SharedPreferences y valores por defecto |
| `PanelItem.kt` | Tipos de mosaico (app, acceso directo, enlace web) y su JSON |
| `AppCatalog.kt` | Apps instaladas, iconos y nombres de los mosaicos |
| `ClockWidget.kt` | Widget de escritorio con la hora y la fecha |
| `WeatherWidget.kt` | Widget de escritorio con la temperatura de HA |
| `WidgetSizing.kt` | Ajusta el texto de los widgets al tamaño que les da el launcher |
| `HomeAssistantWeather.kt` | Lee la temperatura de HA por su API REST |
| `AddShortcutActivity.kt` | Acepta los «Añadir a pantalla de inicio» de otras apps |
| `SettingsActivity.kt` | Pantalla de ajustes |

## Licencia

[MIT](LICENSE).

## Ideas siguientes

- Publicar presencia y estado de pantalla en Home Assistant por MQTT y
  aceptar órdenes (encender, cambiar de vista).
- Volver al panel tras N minutos en otra app.
