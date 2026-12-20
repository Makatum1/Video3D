# Video3D — Reglas del Proyecto

## Flujo de Trabajo Automático tras Modificaciones

Cada vez que se realice cualquier cambio o modificación en la aplicación y se vaya a dar por finalizada la tarea, se debe ejecutar OBLIGATORIAMENTE la siguiente secuencia de 4 pasos:

1. **Revisión de las modificaciones realizadas**: Comprobar el diff de cambios, validar la compilación sin errores ni advertencias y ejecutar los tests unitarios (`./gradlew :app:testDebugUnitTest`) asegurando que todo funcione limpiamente y sin regresiones.
2. **Creación del APK y ZIP en el lugar y nombre correspondiente**: Generar el nuevo APK firmado en Release y el archivo ZIP del código fuente listo para compilar con Google/Android Studio (`./gradlew assembleRelease`), verificando que siempre se llamen `Video3D.apk` y `Video3D.zip`, usen el versionado automático por fecha (`versionCode = YYMMDD` y `versionName = "YY.MM.DD"`), y se guarden/sobreescriban por defecto en:
   `C:\Users\perez\Desktop\basura\Aplicaciones\Video3D\Video3D.apk`
   `C:\Users\perez\Desktop\basura\Aplicaciones\Video3D\Video3D.zip`
   (además de en `app/build/outputs/apk/release/Video3D.apk`).
3. **Subida en el apartado correspondiente en GitHub**: Añadir los cambios (`git add`), realizar commit con un mensaje descriptivo y hacer push a la rama principal en GitHub (`git push origin main`), asegurando que el estado remoto y local quede limpio y sincronizado.
4. **Resumen del día**: Mostrar en la respuesta un resumen claro y estructurado con todo lo que se ha modificado y realizado durante ese día (sin mostrar bloques de código en las respuestas).

## Generación de APK y ZIP del Proyecto

- **Nombre y Ubicación fija del APK y ZIP**: Cada vez que se genere un APK o se finalicen cambios, los archivos finales deben llamarse siempre `Video3D.apk` y `Video3D.zip` y guardarse (sobreescribiendo si ya existen) por defecto en:
  `C:\Users\perez\Desktop\basura\Aplicaciones\Video3D\Video3D.apk`
  `C:\Users\perez\Desktop\basura\Aplicaciones\Video3D\Video3D.zip`
  (mediante las tareas `copyVideo3DReleaseApk` y `bundleVideo3DProjectZip` configuradas en `app/build.gradle.kts`, ejecutadas automáticamente al finalizar `assembleRelease`).
- **Contenido del ZIP**: Incluye todos los códigos, módulos y archivos necesarios para compilar directamente en Google/Android Studio (código fuente, recursos, configuración de Gradle y wrappers), excluyendo artefactos temporales, secretos y cachés (`build`, `.gradle`, `.idea`, `.git`, `.antigravity`, `.aistudio`, `.vscode`, `.kotlin`, `.env`, `local.properties`, keystores y binarios).
- **Versionado automático por fecha**: En `app/build.gradle.kts`, `versionCode` y `versionName` se calculan automáticamente a partir de la fecha actual (`LocalDate.now()`) con el formato `YYMMDD` (entero) para `versionCode` y `"YY.MM.DD"` para `versionName` (igual que en Travel-Cash).
- **Firma de Release**: Las credenciales del keystore (`TRAVEL_CASH_STORE_FILE`, `TRAVEL_CASH_STORE_PASSWORD`, `TRAVEL_CASH_KEY_ALIAS`, `TRAVEL_CASH_KEY_PASSWORD`) se leen desde el `gradle.properties` del usuario (fuera del repositorio) —con respaldo a variables de entorno `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`— y nunca deben escribirse ni subirse a archivos rastreados por Git.

## APIs y Secretos

- **Mapbox (`MAPBOX_ACCESS_TOKEN`)**: Token público de Mapbox (`pk.*`) necesario para el mapa satélite y relieve 3D. Se inyecta mediante el plugin Secrets Gradle desde el archivo `.env` local (nunca subir `.env` a Git).
- **Gemini (`GEMINI_API_KEY`)**: Si se utiliza en el proyecto, se configura igualmente en `.env` (nunca subirlo a Git).
