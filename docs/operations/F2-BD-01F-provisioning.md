# F2-BD-01F — preparación de una base institucional nueva

**Estado al 19/12/2026:** PREPARADO — PENDIENTE DE APROBACIÓN/INSUMOS. Este documento es un procedimiento futuro; no registra operación institucional. La fuente ejecutable del mecanismo es [D.4](F2-BD-01D4-provisioning.md); la evidencia de código y PostgreSQL sintético es [E, §56](F2-BD-01E-validation.md). Ante una divergencia entre este plan y el artefacto aprobado, detener y revisar el contrato real. Ningún sobre, fixture, certificado, puerto o autorización de E se reutiliza.

## Frontera y responsables

El responsable de IDENTIPAT-IA selecciona **un ambiente y una operación**. Plataforma/DBA comprueba el destino, custodia credenciales/CA/archivos protegidos y aprueba digests por canal independiente; el responsable funcional y las áreas de contenido, legal y privacidad aprueban fuentes y riesgo DNI/CE. El operador ejecuta solo la operación autorizada y registra recibos redactados. Se requiere aprobación separada para **preflight con conexión, create, bootstrap/prepare-permissions, open, arranque y tráfico**. La aprobación de `open` se vincula al OID y al manifiesto efectivamente comprobados. La DB de producción debe ser nueva, dedicada e inexistente antes de `create`; no restaurar, adoptar ni copiar bases o datos de DEV/QA. Una QA dedicada tampoco es la infraestructura sintética de E.

## Matriz única de insumos y decisiones

`Verificado local` acredita solo el contrato de código/documentos. `Pendiente de entrega` o `pendiente de aprobación` impide el paso que consume el dato. La fuente/propietario indicado debe aportar evidencia externa sin poner secretos ni datos personales en este repositorio.

| Insumo | Fuente / propietario | Formato requerido por el código | Estado | Evidencia / referencia y acción siguiente |
|---|---|---|---|---|
| Ambiente, propósito, operador y ventana | Responsable / plataforma | Una operación identificada; `target.environment=F_INSTITUTIONAL`, UUID `operationId` no cero y `approvalReference` externa | Pendiente de aprobación | `ProvisioningTarget`; elegir QA/preproducción dedicada o producción, ventana, alcance y responsables antes de conectar. |
| Clúster y DB nueva | DBA / plataforma | `host`, TCP `port`, `database` inexistente, `maintenanceDatabase` distinta, `expectedServerAddress` igual a `inet_server_addr()::text`; primario PG16, OID observado tras crear | Pendiente de entrega | `ProvisioningTarget`, `DbIdentity`, D.4; acreditar aislamiento, capacidad, mantenimiento, IP/puerto observados, identidad de clúster y ausencia de DB objetivo. Nombre `identipatdb` está protegido. |
| Esquema e historia | Código / DBA | `USR_IDENTIPAT_IA`, `public.flyway_schema_history`, V1–V18 | Verificado local | `SchemaContract`, `ProvisioningRunner`; verificar catálogo real solo en destino autorizado. No elegir otro nombre de esquema. |
| Roles y acceso | DBA / plataforma | `controlRole` superusuario directo de control, `migratorRole` owner, `runtimeRole` LOGIN distinto sin membresía, privilegio elevado ni ownership | Pendiente de entrega | D.4/`PrivilegePlan`; aprobar roles, ACL heredadas/default, red y custodia de cada clave. Runtime permanece sin CONNECT hasta `open`; no GRANT ALL ni acceso PUBLIC. |
| TLS y custodia | Plataforma / seguridad | JDBC del CLI `sslmode=verify-full&targetServerType=primary`; CA/endpoint/SAN verificables por pgjdbc, credenciales por entorno protegido, digests SHA-256 externos | Pendiente de entrega | `ProvisioningTarget.jdbcUrl`; probar CA y nombre en preflight autorizado. No colocar secretos en argumentos, historial, Git ni evidencia. |
| Artefacto y topología | Plataforma / aplicación | Java 21, classpath del CLI; backend Spring `prod`, Angular servido por Java, Python interno, proxy/Caddy y DNS/certificados según topología aprobada | Pendiente de aprobación | `IdentipatIaApplication`, `deploy/qa/compose.yml`, guía de despliegue; entregar diagrama, imágenes/digests, host/puertos, red, rutas, capacidad y configuración efectiva. QA es ejemplo, no topología institucional acreditada. |
| Perfil, límites e integraciones | Aplicación / plataforma | `DB_URL/USER/PASSWORD`, `IDENTIPAT_ENV`, `IDENTIPAT_OPEN_AUTH_PATH/SHA256`, `JWT_SECRET`, `STANDARD_SESSION_PEPPER`, `ANALYSIS_IDEMPOTENCY_HMAC_SECRET`, `CORS_ALLOWED_ORIGINS`, `IDENTIPAT_AI_*`, proveedor OpenAI o Gemini y `PREPROCESSING_*` existentes | Pendiente de entrega | `application.yml`, `application-prod.yml`, composición QA; decidir valores/custodia, capacidades, política IA y endpoint Python. Verificar `spring.flyway.enabled=false`, `spring.sql.init.mode=never`, Hibernate `validate`; no habilitar IA para smoke sin autorización. |
| Siete guías activas | Contenido institucional / dueño funcional | `guides[]`: UUID, `type`, `version`, `status`, `description`, HTML sanitizado, hash y `lastVerifiedAt`/`activatedAt`; una ACTIVE por tipo | Pendiente de aprobación | `BootstrapManifest`; entregar versiones/fuentes y referencia de aprobación por tipo: INVENTION_PATENT, UTILITY_MODEL, INDUSTRIAL_DESIGN, COPYRIGHT, DISTINCTIVE_SIGN, PLANT_BREEDER_CERTIFICATE, TRADE_SECRET. DRAFT adicionales solo si aprobados. No usar semillas V7 ni fixture E. |
| Aviso de reporte | Dueño funcional/legal | `disclaimer`: UUID, versión compatible con próxima secuencia, título, contenido, SHA-256 y `activatedAt` | Pendiente de aprobación | `BootstrapManifest`/`BootstrapRunner`; aprobar contenido y versión según secuencia real. No forzarla con `setval`. |
| Documento legal e historia | Área legal / privacidad | `legal`: UUID, título, HTML sanitizado, hash, `effectiveAt`, `capturedAt` no posterior a vigencia | Pendiente de aprobación | `BootstrapManifest`; entregar texto vigente, aprobación y captura histórica inicial. No usar texto de V5/V17 como definitivo. |
| Primer ADMIN | Responsable institucional / seguridad | `admin`: nombre, apellidos, tipo/número documento, nacimiento, género, correo, teléfono, profesión; clave solo `IDENTIPAT_ADMIN_PASSWORD` | Pendiente de aprobación | `BootstrapManifest`, `SecurityConfig`; validar identidad/atributos por canal protegido y custodiar clave inicial aparte; no incluir PII en esta matriz o recibos. |
| Auditoría de host/UTC/IP | Plataforma / seguridad | `HOSTNAME` o `COMPUTERNAME` real (máx. 80), reloj UTC; IP de `ClientIpResolver` desde peer de transporte | Pendiente de entrega | `TechnicalIdentityProvider`, `TimeConfig`, `UserAuditConfiguration`: lista de proxies confiables actualmente vacía. Comprobar peer no reescrito en Docker/Caddy; aceptar IP de proxy si no se puede probar cadena. CIDR de confianza exige cambio funcional separado y prueba de topología; no activar por suposición. |
| Identidad STANDARD por DNI/CE | Privacidad / seguridad / responsable | `PRE:SESSION_CREATE` indica preautenticación, no prueba de titularidad | Pendiente de aprobación | `AuditContext`, flujo de sesión; decisión institucional explícita sobre riesgo, controles y uso. Si se exige otro mecanismo, bloquear apertura productiva y tramitar cambio funcional separado. |
| Evidencia, backup y recuperación | Plataforma / DBA / responsable | Repositorio externo protegido para target, manifest, open, digests, recibo y acta redactada; RPO/RTO y plan de tráfico/sesiones | Pendiente de aprobación | D.4; aprobar retención, acceso, backup verificable y ruta de recuperación/cutover sin pérdida de datos. |

## Contratos y secuencia futura, sujetos a autorización

**0. Preflight de solo lectura, ya autorizado para el destino elegido.** Plataforma coteja versión/digest del artefacto con `develop` aprobado, V1–V18 y firma TSV; observa clúster primario PG16, `inet_server_addr()::text`, puerto, CA/SAN y `verify-full`, versión de roles y privilegios, red, espacio/backup, proceso/hostname, perfiles y propiedades efectivas. Comprueba DB objetivo inexistente; la base de mantenimiento sirve solo al rol de control. No hay workers ni tráfico del destino nuevo. El runbook de QA (`deploy/qa/README.md`) presupone Flyway en arranque y su `compose.yml` no entrega `IDENTIPAT_OPEN_AUTH_*` ni JDBC `verify-full`; no sirve tal cual para F. Plataforma debe resolver configuración de arranque sin modificar el mecanismo D.4. El método exacto de consulta de infraestructura depende de la plataforma; DBA lo documenta y aprueba antes de operar.

**1. Autorizaciones y archivos.** Plataforma genera `target.json` externo con los 11 campos de `ProvisioningTarget`, aprueba SHA-256 de sus bytes por otro canal y lo inyecta como `IDENTIPAT_APPROVED_TARGET_SHA256`. La dirección observada admite IP literal o host prefix `/32` (IPv4) o `/128` (IPv6), según código; debe coincidir literalmente con DB. Prepara tres roles existentes distintos y credenciales custodiadas. `manifest.json` aprobado usa el contrato exacto de `BootstrapManifest`, `fixture=false`, mismo `operationId/environment/approvalReference`, `sourceReference/sourceVersion`, siete guías activas, aviso, legal y ADMIN. Su SHA externo es `IDENTIPAT_APPROVED_MANIFEST_SHA256`. No derivar la aprobación del hash calculado por el operador. El recibo se creará en ruta protegida inexistente (`CREATE_NEW`). No usar rutas dentro del repositorio.

**2. Crear y migrar, solo con autorización `create`.** Desde `backend` en PowerShell/Windows con Java 21, Maven Wrapper y dependencias aprobadas disponibles, el CLI separado usa `target/classes` y dependencias runtime. El operador debe fijar rutas protegidas, CA/configuración pgjdbc y variables de entorno mediante el almacén de plataforma antes de lanzar; el modo de inyección de CA depende del runtime aprobado y se prueba en el preflight. `IDENTIPAT_CONTROL_PASSWORD` y `IDENTIPAT_MIGRATOR_PASSWORD` no van en argumentos ni scripts versionados. Construir una vez el artefacto aprobado y cotejar su digest. Estos son los comandos del contrato D.4, **no órdenes de ejecución para esta pasada**:

```powershell
Set-Location <ruta-aprobada-al-backend>
.\mvnw.cmd -DskipTests package
.\mvnw.cmd dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/provisioning-lib
$ProvisioningClasspath = 'target/classes;target/provisioning-lib/*'
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli create <target.json> <receipt-output.json>
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli bootstrap <target.json> <receipt.json> <manifest.json>
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli prepare-permissions <target.json> <receipt.json>
java -cp $ProvisioningClasspath com.mnk.identipatia.provisioning.ProvisioningCli open <target.json> <receipt.json> <open-authorization.json> <manifest.json>
```

El orden de los cuatro `java` es secuencial y cada uno tiene autorización propia conforme a la frontera anterior. `create` crea con `template0`, cierra conexiones, revoca PUBLIC y habilita solo al migrador; verifica OID, identidad, aislamiento, historia y objetos vacíos. `ProvisioningRunner.flywayOptions()` fija `classpath:db/migration`, historia en `public`, target 18, `validateOnMigrate=true`, `baselineOnMigrate=false`, `cleanDisabled=true`, `outOfOrder=false` y lock PostgreSQL **de sesión** (`flyway.postgresql.transactional.lock=false`); ello no desactiva la transacción de V18. `BoundFlywayDataSource` valida cada conexión y liga/relee seis GUC de sesión por conexión. Verificar 18 migraciones exitosas y `validate`, checksum/hashes, 19 tablas, 290 columnas, 147 constraints, índices, dos secuencias y 19 tablas sin filas antes del bootstrap. El recibo contiene OID/IP/puerto/instante DB, no credenciales. Conservarlo bajo custodia.

**3. Bootstrap y ACL, bajo autorización de siembra.** Inyectar también `IDENTIPAT_ADMIN_PASSWORD` por canal protegido. `bootstrap` exige manifiesto validado, CONNECT runtime cerrado y ausencia de otras sesiones; escribe en transacción contadores/guías, aviso, historia/legal y primer ADMIN en seis tablas, con actores BST y campos INS completos/UPD nulos. Corroborar siete tipos y contadores, hash/contenido aprobados, versión del aviso, documento/historia y ADMIN, y cero filas operativas. No crear STANDARD, sesiones, consentimientos, consultas, binarios ni resultados IA. El contrato admite no-op exacto en reejecución, pero no programarla institucionalmente. `prepare-permissions` aplica la matriz de D.4: grants por tabla, USAGE de esquema, SELECT de historia y USAGE de dos secuencias; comprueba runtime sin CONNECT/TEMP/CREATE, sin ownership o membresías. Plataforma revisa también ACL/default y red. Un fallo detiene la operación.

**4. Apertura separada.** Solo después de postcondiciones, contenido, privacidad y topología conformes, plataforma aprueba `open-authorization.json` con `operationId`, `environment`, `database`, `oid`, `address`, `port`, `runtimeRole`, `bootstrapManifestSha256`, `approvalReference` distinta de create, y entrega `IDENTIPAT_APPROVED_OPEN_SHA256` por canal distinto. `open` coteja identidad/recibo/manifiesto/ADMIN/ACL y concede CONNECT en transacción. No otorgar CONNECT manualmente ni por éxito de migración. El mismo archivo y SHA llegan al runtime como `IDENTIPAT_OPEN_AUTH_PATH` y `IDENTIPAT_OPEN_AUTH_SHA256`, con `IDENTIPAT_ENV=F_INSTITUTIONAL` y solo credencial runtime. Plataforma controla edición/lectura del archivo. La autorización de E no vale aquí.

**5. Arranque, smoke y tráfico.** Con artefacto/perfil `prod` aprobados, backend recibe URL JDBC del nuevo destino con TLS verificado, rol runtime, secretos propios y autorización open. Confirmar sin revelar valores que no hay credencial migradora, seis GUC de provisioning, Flyway runtime ni SQL init. `RuntimeGate` se ejecuta en `ApplicationPreparedEvent` antes de HTTP/worker; después Hibernate `validate`. Mantener entrada externa cerrada hasta salud/aceptación. Comprobar read-only identidad/OID/historia, catálogo, seis tablas iniciales, ausencia de datos operativos y ACL; salud backend, `preprocessing /health`, y ruta proxy/Angular/TLS/cookie/CORS. Verificar en entorno autorizado IP de cliente y hostname de auditoría. En QA dedicada, solo smoke ADMIN/sesión/consentimiento con identidad sintética aprobada; en producción, solo comprobaciones no invasivas y cuenta institucional dentro del alcance explícito. IA real y datos de prueba en producción requieren autorización distinta. El endpoint y comando de salud del backend se fijan por plataforma: la composición QA prueba `/`; no extrapolarlo como sonda productiva.

**6. Cierre y recuperación.** Acta externa redactada: autorizaciones/digests, commit/artefacto, OID/destino, checks de historia/catálogo/contenido/ACL/gate, salud, hora, operador, estado de servicios, custodia y aceptación. No poner PII, claves, prompts ni respuestas en logs/evidencia. Confirmar backup y plan de recuperación aprobado. Ante cualquier divergencia: detener, bloquear tráfico y aislar destino; mantener runtime excluido según plataforma, preservar recibo/logs redactados y solicitar decisión. No `DROP`, `TRUNCATE`, `clean`, `repair`, `baseline`, `setval`, `restore`, reset, adopción ni reintento automático sobre la misma base. `REVOKE CONNECT` no termina sesiones existentes: plataforma comprueba sesiones y red. La recuperación de la DB nueva requiere decisión sobre destino independiente nuevo o investigación autorizada; la reversión del despliegue/cutover se planifica aparte sin alterar el entorno anterior ni perder datos.

## Desarrollo local Windows con V18 persistente

El responsable completó manualmente D.4 sobre la base `identipat_dev_v18`, OID observado 16390, con contenido sintético y `E_ISOLATED`. PostgreSQL 16.15 se ejecuta en `identipat_dev_v18_pg`, red `identipat_dev_v18_net` (172.30.84.0/24, IP 172.30.84.10) y volúmenes `identipat_dev_v18_data` y `identipat_dev_v18_tls`. La publicación correcta es **127.0.0.1:55434 → 55434/TCP**, con PostgreSQL escuchando también en 55434 dentro del contenedor. En el arranque cotidiano se usa `identipat_v18_runtime`. El PostgreSQL anterior sigue en el puerto 5433 con su propio volumen.

### Primera instalación en una máquina nueva

1. En Windows, instala JDK 21, Node/npm y Docker Desktop con contenedores Linux. Usa una copia de `develop` que incluya el setup. Si falta la imagen local, ejecuta `docker pull docker.io/library/postgres:16`. Prepara las dos cachés de Maven desde la misma sesión y con la misma configuración que usarás para el setup.

   - **Distribución de Maven.** El Wrapper toma la versión de `backend/.mvn/wrapper/maven-wrapper.properties`. Guarda el ejecutable en `wrapper\dists` bajo `MAVEN_USER_HOME` si está definido, o bajo `$HOME\.m2` por defecto. Usa una ruta absoluta para una caché personalizada. Si configuras `MVNW_REPOURL` para descargar la distribución desde un mirror, mantenlo igual al preparar la caché y al ejecutar el setup.
   - **Repositorio local de dependencias y plugins.** Maven usa por defecto `${user.home}/.m2/repository`. Si necesitas otra ubicación, configura `<localRepository>` con una ruta absoluta en el `settings.xml` de tu usuario. `MAVEN_USER_HOME` cambia la caché del Wrapper y el repositorio de dependencias se configura por separado. Más información en [Maven Wrapper](https://maven.apache.org/tools/wrapper/) y [configuración de Maven](https://maven.apache.org/guides/mini/guide-configuring-maven.html#Configuring_your_Local_Repository).

   ```powershell
   Push-Location backend
   try {
       # Instala la distribución del Wrapper si falta y muestra su versión.
       .\mvnw.cmd --version
       if ($LASTEXITCODE -ne 0) { throw 'No se pudo preparar Maven Wrapper.' }
       # Llena el repositorio local con las dependencias y plugins de los dos comandos del setup.
       .\mvnw.cmd -DskipTests package
       if ($LASTEXITCODE -ne 0) { throw 'Falló la preparación de package.' }
       .\mvnw.cmd dependency:copy-dependencies -DincludeScope=runtime -DoutputDirectory=target/provisioning-lib
       if ($LASTEXITCODE -ne 0) { throw 'Falló la preparación de dependency:copy-dependencies.' }
   } finally { Pop-Location }
   ```

   Para comprobar que las dependencias están preparadas, repite los dos últimos comandos con `-o` después de confirmar que `--version` funciona. `-Plan` comprueba la distribución del Wrapper en disco. El setup ejecuta los dos comandos offline antes de crear recursos DEV, por lo que un plugin o una dependencia faltante se detecta en esa etapa.

2. Desde la raíz ejecuta primero `.\scripts\setup-dev-v18-ps51.ps1 -Plan`. Si reporta `NUEVO` y los requisitos están disponibles, ejecuta `.\scripts\setup-dev-v18-ps51.ps1`. El setup vuelve a comprobar el destino, usa Maven en modo offline y pide aprobación sobre el destino/ID de imagen y sobre cada propuesta de D.4. Revisa los archivos privados antes de confirmar sus digests. Ante un estado parcial conserva los recursos para diagnóstico.
3. Crea y guarda en tu gestor **cuatro contraseñas propias**. El setup las pide enmascaradas y con confirmación. Usa 12 a 72 caracteres ASCII visibles, sin espacios. **CONTROL** inicializa PostgreSQL y conserva una copia en `control-init.secret` bajo la ACL privada porque se monta para el entrypoint. **OWNER** ejecuta el CLI y es dueño del esquema. **RUNTIME** es la única contraseña que piden los launchers. **ADMIN** inicia sesión en Angular como la cuenta sintética. OWNER, RUNTIME y ADMIN permanecen en tu gestor. Conserva los archivos privados para esta máquina.
4. Si aceptas la creación de un `.env` nuevo, el setup genera JWT y pepper propios con IA desactivada. En un `.env` existente puede agregar, previa confirmación, las dos claves de seguridad ausentes y conserva los valores existentes, incluidos los vacíos. Completa manualmente cualquier valor vacío y aporta tu configuración y credenciales autorizadas si habilitas IA.
5. Un setup exitoso deja `setup-complete.txt` en la carpeta privada con OID, puerto y resultados de las verificaciones. Usa uno de los launchers de la sección de arranque cotidiano y repítelo para reiniciar la aplicación. Para confirmar que el setup sigue siendo de un solo uso, puedes volver a ejecutar **solo** `-Plan` y observar `EXISTENTE`. El marcador y el recibo permanecen con el mismo OID. Haz una comprobación HTTP de `/legal-document`, TLS del pool y persistencia. Usa el smoke acotado descrito abajo.

### Preparar una vez la custodia local

1. En `%LOCALAPPDATA%\IDENTIPAT-IA\dev-v18` conserva la autorización existente como `open-authorization.json`, la CA existente como `postgresql\root.crt` y el secreto HMAC DEV persistente existente como `idempotency-hmac.secret`. Conserva las ACL del directorio. Estos archivos permanecen fuera del repositorio.
2. Con un editor, guarda **el SHA-256 de apertura ya aprobado por el canal de custodia** en `open-authorization.sha256`, en esa misma carpeta. Guarda solo sus 64 caracteres hexadecimales en una línea. Si falta el digest aprobado, recupéralo de la custodia antes de arrancar. El launcher normaliza el digest a minúsculas y compara los bytes exactos del JSON antes de invocar Java. Un hash calculado a partir del JSON por sí solo no acredita la aprobación.
3. Conserva `JWT_SECRET`, `STANDARD_SESSION_PEPPER`, IA, límites, CORS y preprocesamiento en el `.env` funcional. Si usas Gemini, conserva `GOOGLE_APPLICATION_CREDENTIALS` como ruta absoluta o el ADC de gcloud del entorno original. El launcher resuelve ADC antes de aislar `APPDATA` para pgjdbc. La contraseña PostgreSQL runtime se introduce enmascarada una vez por invocación y se entrega a Java mediante el entorno del hijo.

### Arranque cotidiano

Desde la raíz, ejecuta un modo a la vez. Comprueba antes que los puertos de ese modo estén libres. Cierra normalmente tus propios procesos si siguen ocupados.

```powershell
.\scripts\run-backend-dev-ps51.ps1
# Para trabajar con hot reload, cierra el modo anterior y ejecuta:
.\scripts\run-dev-hot-reload-ps51.ps1
```

El modo integrado se sirve en `http://localhost:8082` y el modo hot reload usa `http://localhost:4200` con proxy a Java en 8082. Ambos comprueban archivos privados, topología Docker y puertos. Reutilizan Python cuando está sano y, cuando procede, Compose inicia únicamente `preprocessing` con `--no-deps`. Maven empaqueta el backend y Java ejecuta el JAR con `dev`, el gate D.4, `verify-full`, Hibernate en `validate` y análisis de imagen habilitado. La comprobación de arranque exige que el Java iniciado escuche en 8082 y responda HTTP 200 en `/legal-document`.

Los launchers priorizan `JAVA_HOME` cuando proporciona Java 21 y, para compilar, un JDK 21. Si deben buscar en `PATH` y encuentran varias instalaciones Java 21 distintas, indica la que quieres usar mediante `JAVA_HOME`. Maven y Spring usan la misma instalación. Cuando el modo requiere npm, se usa el primer `npm.cmd` válido de `PATH`. La contraseña runtime se solicita de forma enmascarada antes de iniciar las compilaciones.

Para reutilizar `backend/target/identipat-ia-0.0.1-SNAPSHOT.jar`, ejecuta el modo correspondiente con `-SkipBuild`.

```powershell
.\scripts\run-backend-dev-ps51.ps1 -SkipBuild
.\scripts\run-dev-hot-reload-ps51.ps1 -SkipBuild
```

`-SkipBuild` omite el build de Angular para el paquete integrado y el empaquetado Maven. El modo integrado requiere que el JAR ya contenga Angular. El modo hot reload sigue ejecutando el servidor de desarrollo de Angular. Las comprobaciones de autorización, infraestructura, TLS, RuntimeGate y salud HTTP se ejecutan en ambos modos.

Para una referencia inmutable, el launcher coteja el SHA configurado con el ID efectivo del contenedor. Si la referencia es un digest de repositorio, primero comprueba que Docker lo resuelva a ese ID. También exige metadatos `PG_MAJOR=16` y que la etiqueta local `postgres:16` identifique la misma imagen. Si la etiqueta cambió o ya no existe, guarda en `postgres-image.id`, dentro de la carpeta privada DEV, el **ID de imagen PostgreSQL 16 aprobado de forma independiente**, en formato `sha256:` seguido de 64 caracteres hexadecimales. Usa el ID aprobado de la imagen local. El digest del manifiesto del repositorio es un identificador distinto en Docker. El launcher inspecciona las referencias locales sin descargar ni cambiar imágenes.

Si el contenedor está detenido y el operador comprueba que corresponde a la instancia aprobada, puede iniciarlo con `docker start identipat_dev_v18_pg`. Si el gate falla, revisa la custodia de JSON/digest y CA, rol runtime, publicación, IP, OID y catálogo del destino aprobado. Conserva la base para diagnóstico. La conexión cotidiana no requiere ejecutar D.4 de nuevo.

### Único smoke de aceptación por el responsable

- Ejecuta ambos modos sucesivamente. Registra perfil dev, aceptación de RuntimeGate, arranque JPA/Hikari/Tomcat 8082 y respuesta de Angular. Conserva solo extractos redactados.
- En mantenimiento autorizado sobre la instancia DEV, verifica la sesión del pool real mediante la consulta de lectura siguiente. Registra únicamente rol, base y estado TLS.

  ```sql
  SELECT a.usename, a.datname, s.ssl, s.version
  FROM pg_stat_activity AS a
  JOIN pg_stat_ssl AS s USING (pid)
  WHERE a.usename = 'identipat_v18_runtime'
    AND a.datname = 'identipat_dev_v18';
  ```

- Consulta un análisis previo y una descarga administrativa. Si el uso de IA está autorizado, basta un análisis breve de texto o imagen con datos sintéticos. Conserva como evidencia aportada las pruebas previas de texto, PDF, imagen y audio.
- Antes y después de reiniciar solo el backend verifica OID, 18 entradas exitosas en `public.flyway_schema_history` y persistencia de las filas o del análisis previo elegido. Para el reinicio opcional de PostgreSQL, detén primero tus procesos de aplicación y, con autorización operativa local, usa `docker restart identipat_dev_v18_pg`. Verifica el mismo OID, volumen, CA e IP antes de volver a comprobar el gate. Registra como pendiente el reinicio de PostgreSQL si no se realiza.

## Smoke V18 de CI

El perfil ordinario de backend se ejecuta desde `backend` con `./mvnw -B -Pci-ordinary clean test`. Mantiene las cinco migraciones autónomas de Testcontainers y el negativo de arranque sin autorización. El perfil excluye por clase las 17 integraciones que requieren recursos de E. Para una corrida E autorizada, usa los selectores del [runbook E](F2-BD-01E-validation.md) sin activar `ci-ordinary`. La ruta de E conserva su aprobación y custodia por separado.

### Política de delegación v18-ci-v1

El responsable del repositorio debe aprobar de forma explícita esta política y registrar la referencia de esa decisión en la variable de repositorio `IDENTIPAT_CI_SMOKE_AUTHORITY`, con formato `v18-ci-v1/<referencia-aprobada>`. La variable identifica una delegación, no guarda credenciales. Sin ella, el job obligatorio falla antes de construir o aprovisionar el smoke. Retirar la variable revoca la delegación para nuevas ejecuciones.

La delegación se limita a un destino nuevo por intento en un runner GitHub hospedado Linux. El script fija el socket Docker local, PostgreSQL 16 oficial, la red interna exclusiva del intento, nombres etiquetados, base sintética, roles separados y ningún puerto publicado al host. La propuesta de target se coteja con observaciones Docker y PostgreSQL por TLS y con la ausencia de la base. La de manifiesto requiere OID, historial, catálogo vacío y CONNECT cerrado, y se coteja con el fixture compartido. La de apertura verifica que el manifiesto se sembró, la base sigue cerrada y la identidad corresponde al recibo. El CLI D.4 comprueba cada aprobación y sus postcondiciones. Los digests se guardan por fase en custodia temporal separada y se verifican antes de usar los documentos.

El CLI se carga con `PropertiesLauncher` desde el JAR de la imagen integrada exacta. El backend recibe únicamente acceso runtime, CA y documento de apertura. El smoke comprueba TLS del pool, `/legal-document`, SPA, assets, 404 de API, acceso ADMIN y contenido del contenedor. No invoca IA. La limpieza comprueba nombres, etiqueta e IDs del intento. Se conserva el código de salida y se informa la etapa de fallo y el estado del contenedor sin volcar logs o secretos.

La modalidad de PR corre en un runner sin secretos del smoke ni credenciales Git persistidas. Mantiene los eventos y permisos existentes de publicación. El smoke es obligatorio y antecede a la publicación de la imagen integrada en push.

### Ejecución local con autorización separada

En Linux con Docker local, Bash, jq, OpenSSL, curl y PowerShell 7 disponibles, solicita autorización expresa para una sola corrida. El alcance consiste en una red Docker interna, contenedores efímeros etiquetados, custodia temporal, PostgreSQL 16 en 5432 interno y HTTP de la app en 8082 interno. Ambos puertos quedan dentro del scope y el script limpia solo sus propios recursos. La referencia de autorización local es distinta de la delegación de GitHub. Con alcance aprobado, desde la raíz:

```bash
docker pull docker.io/library/postgres:16
docker build -t identipat-integrated:local .
bash scripts/smoke-integrated-image.sh identipat-integrated:local --local 'v18-ci-v1/<referencia-aprobada>'
```

El operador confirma la operación antes de crear recursos y aprueba los digests de target, manifiesto y apertura en sus respectivas etapas. Ante un fallo, revisa la etapa indicada y la limpieza; no se reanuda un destino parcial ni se ejecuta la fase E a modo de diagnóstico. Las comprobaciones puras del script se ejecutan con `bash scripts/smoke-integrated-image.tests.sh`.
