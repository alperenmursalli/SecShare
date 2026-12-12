# SecShare — Teknik Dokümantasyon

Güvenlik odaklı, kendi sunucunda barındırılabilen (self-hosted) dosya paylaşım servisi.
Spring Boot + PostgreSQL. Bu belge projeyi **çalıştırmak**, **mimariyi anlamak**, **API'yi
kullanmak** ve **tasarım gerekçelerini** öğrenmek için tek kaynaktır.

> Son güncelleme: 2026-12-12 · Java 17 · Spring Boot 3.4.2 · PostgreSQL 16
>
> ⚠️ Eğitim / güvenlik testi amaçlı geliştirildi. Herkese açık internette çalıştırırken
> hassas veri koyma ve erişimi kısıtla.

## İçindekiler
1. [Genel bakış & felsefe](#1-genel-bakış--felsefe)
2. [Teknoloji yığını](#2-teknoloji-yığını)
3. [Ön gereksinimler](#3-ön-gereksinimler)
4. [Yapılandırma (env değişkenleri)](#4-yapılandırma-env-değişkenleri)
5. [Çalıştırma](#5-çalıştırma)
6. [Hızlı deneme (curl)](#6-hızlı-deneme-curl)
7. [Mimari](#7-mimari)
8. [Çekirdek akışlar](#8-çekirdek-akışlar)
9. [Burn-after-reading & atomiklik](#9-burn-after-reading--atomiklik-)
10. [Güvenlik tasarım kararları](#10-güvenlik-tasarım-kararları)
11. [HTTP API](#11-http-api)
12. [Veri modeli](#12-veri-modeli)
13. [Testler](#13-testler)
14. [Dağıtım (deployment) & CI/CD](#14-dağıtım-deployment--cicd)
15. [Bilinen tasarım borçları](#15-bilinen-tasarım-borçları)
16. [Sorun giderme](#16-sorun-giderme)
17. [İlgili belgeler](#17-ilgili-belgeler)

---

## 1. Genel bakış & felsefe

Her kullanıcı kendi özel alanına dosya yükler ve bunları **kontrollü biçimde** paylaşır:
süresi dolan public linkler, belirli kullanıcılara doğrudan erişim, ya da toplu e-posta
"audience" listeleri. Ayırt edici iddiası "güvenlik odaklı efemeral paylaşım": şifre, son
kullanma, indirme limiti ve **burn-after-reading** (okununca kendini imha eden paylaşım).
Yüklenen dosyalar diske yazılmadan önce zararlı yazılım taramasından geçer.

**Tasarım felsefesi**
- **Yetki her zaman sunucuda doğrulanır** — istemciye asla güvenilmez.
- **Capability (yetenek) tabanlı public erişim** — public linkte kimlik yoktur; *token'ın
  kendisi* yetkidir, bu yüzden token tahmin edilemez (kriptografik rastgele).
- **Fail-closed** — şüpheli durumda erişimi reddet (geçersiz JWT → anonim → 401/403).
- **Küçük, bağımsız katmanlar** — controller ince, iş mantığı serviste, kalıcılık
  repository'de.

---

## 2. Teknoloji yığını

| Katman | Seçim | Neden |
|--------|-------|-------|
| Dil / Runtime | Java 17 | Olgun güvenlik ekosistemi, geniş kütüphane |
| Framework | Spring Boot 3.4.2 (Web, Security, Data JPA, Mail, Validation) | Hızlı, merkezi güvenlik filter chain |
| Kimlik doğrulama | JWT (jjwt 0.12.5), BCrypt (strength 12) | Stateless auth; yavaş, tuzlu parola hash'i |
| Kalıcılık | Spring Data JPA + Hibernate | Boilerplate azaltır; atomik UPDATE/lock için JPQL erişimi |
| Veritabanı | PostgreSQL 16 | Satır-seviye kilit (`SELECT ... FOR UPDATE`) burn yarışı için şart |
| Şema | Hibernate `ddl-auto=update` | Flyway bağımlı ama devre dışı; şema entity'lerden otomatik |
| Zararlı yazılım tarama | Dahili sezgisel tarayıcı (hep açık) + opsiyonel ClamAV (TCP) | Ucuz ilk katman + gerçek dünya kapsamı |
| Frontend | Saf HTML/CSS/JS (`static/`), özel TR/EN i18n | Build adımı yok; XSS yüzeyi küçük |
| Testler | JUnit + Spring Security Test + **Testcontainers** (gerçek Postgres) | Burn gibi DB-kilidine bağlı davranış H2'de test edilemez |
| Paketleme | Maven (`pom.xml` + `mvnw`), çok aşamalı Dockerfile, docker-compose | Makineden bağımsız, tekrarlanabilir build |

**Frontend sayfaları** (`src/main/resources/static/`): `index.html` (ana uygulama),
`share.html` (public link iniş sayfası, `/s/<token>` buraya yönlenir), `guide.html`
(kullanım kılavuzu), `i18n.js` + `share-link.js`, `favicon.svg`.

---

## 3. Ön gereksinimler

Projeyi **iki şekilde** çalıştırabilirsin:

**A) Docker Compose ile (en kolay)** — Docker + Docker Compose v2.

**B) Lokal geliştirme (IDE / mvnw)** — JDK 17 (`java -version` → 17.x) + çalışan bir
PostgreSQL 16. Maven gerekmez; proje `./mvnw` (Maven Wrapper) ile gelir.

Testleri çalıştırmak için ayrıca **çalışan bir Docker daemon** gerekir (Testcontainers
gerçek bir Postgres konteyneri kaldırır).

---

## 4. Yapılandırma (env değişkenleri)

Tüm ayarlar `src/main/resources/application.properties` içinden `${ENV:default}` ile okunur.
`.env.example` dosyasını `.env` olarak kopyalayıp doldur.

### Zorunlu

| Değişken | Açıklama |
|----------|----------|
| `JWT_SECRET` | **Zorunlu.** Base64, çözülünce en az 32 byte. Yoksa uygulama başlamaz (kasıtlı; sabit anahtar sızdırmamak için). Üret: `openssl rand -base64 32` |
| `SPRING_DATASOURCE_USERNAME` | DB kullanıcı adı (compose'da `.env`'deki `DB_USER`) |
| `SPRING_DATASOURCE_PASSWORD` | DB parolası (compose'da `.env`'deki `DB_PASSWORD`) |

### Sık kullanılan opsiyonel değişkenler

| Değişken | Varsayılan | Açıklama |
|----------|-----------|----------|
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/secshare` | DB bağlantısı |
| `DATABASE_URL` | — | Varsa `postgres://...` formatını otomatik JDBC'ye parse eder (`DatabaseConfig`) |
| `JWT_EXPIRATION_MINUTES` | `60` | Token ömrü (dakika) |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | boş | İkisi de verilirse açılışta `ADMIN,USER` hesabı seed edilir (`AdminSeeder`) |
| `STORAGE_PATH` | `uploads` (Docker'da `/app/uploads`) | Dosyaların diske yazıldığı klasör |
| `PORT` | `8080` | HTTP portu |
| `LOG_LEVEL` | `INFO` | Spring Security log seviyesi |
| `CLAMAV_ENABLED` / `CLAMAV_HOST` / `CLAMAV_PORT` / `CLAMAV_TIMEOUT_MS` | `false` / `localhost` / `3310` / `5000` | ClamAV taraması |
| `CLEANUP_ENABLED` / `CLEANUP_INTERVAL_MS` | `true` / `60000` | Süresi dolmuş burn linklerini temizleyen reaper |
| `MAIL_ENABLED` | `false` | SMTP ile audience link e-postası gönderimi |
| `PUBLIC_BASE_URL` | boş | E-postalardaki mutlak linkler için (örn. `https://alan-adin`) |

E-posta değişkenlerinin tamamı (`MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`,
`MAIL_FROM`, `MAIL_SMTP_AUTH`, `MAIL_SMTP_STARTTLS`) için `.env.example`'a bak.

> `ddl-auto=update`: şema otomatik güncellenir. Prod'da enum kolonlarına dikkat — bir enum'a
> yeni değer eklediğinde Hibernate'in ürettiği eski `<tablo>_<kolon>_check` CHECK constraint
> yeni değerle INSERT'i reddeder; eski constraint'i elle DROP etmen gerekir.

---

## 5. Çalıştırma

### Seçenek A — Docker Compose (önerilen)

```bash
# 1) Ortam değişkenlerini hazırla
cp .env.example .env
# .env içini düzenle: DB_USER, DB_PASSWORD, JWT_SECRET (openssl rand -base64 32), ...

# 2) Uygulama + PostgreSQL'i birlikte başlat
docker compose up -d --build

# 3) Logları izle ("Started SecshareApplication" görününce hazırdır)
docker compose logs -f app
```

- `db` servisi: PostgreSQL 16, verisi `pgdata` volume'ünde kalıcı. Host'a **port açmaz**;
  sadece app konteyneri erişir. `pg_isready` ile healthcheck.
- `app` servisi: imaj Dockerfile'dan derlenir, `depends_on ... service_healthy` ile DB hazır
  olmadan başlamaz. Yüklenen dosyalar `uploads` volume'ünde kalıcı. Yalnızca
  **`127.0.0.1:8080`'e** bağlanır — herkese açık yayın için önüne nginx/TLS koy.

Tarayıcıda: <http://localhost:8080/> (ana uygulama), <http://localhost:8080/guide.html>
(kullanım kılavuzu).

Yönetim komutları:
```bash
docker compose ps                # durum
docker compose down              # durdur (veri korunur)
docker compose down -v           # durdur + DB & dosyaları sil
docker compose up -d --build     # kod değişince yeniden derle
```

### Seçenek B — Lokal (mvnw ile)

```bash
# 1) Bir Postgres başlat (tek başına Docker ile örnek)
docker run --name secshare-db -e POSTGRES_DB=secshare \
  -e POSTGRES_USER=secshare -e POSTGRES_PASSWORD=secret \
  -p 5432:5432 -d postgres:16-alpine

# 2) Ortam değişkenlerini ver ve çalıştır
export JWT_SECRET=$(openssl rand -base64 32)
export SPRING_DATASOURCE_USERNAME=secshare
export SPRING_DATASOURCE_PASSWORD=secret
./mvnw spring-boot:run
```

Tablolar ilk açılışta otomatik oluşur (`ddl-auto=update`); ayrı migration adımı yoktur.

### JAR olarak paketleme

```bash
./mvnw clean package            # target/secshare-0.0.1-SNAPSHOT.jar üretir
java -jar target/secshare-0.0.1-SNAPSHOT.jar
```

### Docker imajı nasıl kuruluyor? (`Dockerfile`)

Çok aşamalı (multi-stage) build: **build aşaması** (`temurin:17-jdk-alpine`) önce
`dependency:go-offline` ile bağımlılıkları indirir (katman önbelleği), sonra
`mvnw clean package -DskipTests` ile `.jar` üretir; **çalıştırma aşaması**
(`temurin:17-jre-alpine`) yalnızca `.jar`'ı kopyalayıp `java -jar app.jar` ile başlatır.
Son imaj JDK/Maven/kaynak taşımadığı için küçük ve hızlıdır.

---

## 6. Hızlı deneme (curl)

```bash
# 1) Kayıt → 201 (aynı e-posta tekrar → 409)
curl -X POST http://localhost:8080/api/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"email":"demo@example.com","password":"password123"}'

# 2) Giriş → token al
TOKEN=$(curl -s -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"demo@example.com","password":"password123"}' \
  | python3 -c 'import sys,json;print(json.load(sys.stdin)["accessToken"])')

# 3) Kimlik testi → "Hello demo@example.com"
curl http://localhost:8080/hello -H "Authorization: Bearer $TOKEN"

# 4) Dosya yükle (taranır) → dosya bilgisi, dönen id'yi not et
echo "merhaba secshare" > ornek.txt
curl -X POST http://localhost:8080/api/files/upload \
  -H "Authorization: Bearer $TOKEN" -F "file=@ornek.txt"

# 5) Dosyaları listele
curl http://localhost:8080/api/files -H "Authorization: Bearer $TOKEN"

# 6) İndir
curl http://localhost:8080/api/files/<FILE_ID> \
  -H "Authorization: Bearer $TOKEN" -O -J

# 7) Sil → 204
curl -X DELETE http://localhost:8080/api/files/<FILE_ID> \
  -H "Authorization: Bearer $TOKEN"

# 8) Token'sız erişim → 403
curl -i http://localhost:8080/api/files
```

**Dosya kuralları:** max boyut 50 MB; izinli uzantılar `pdf, png, jpg, jpeg, txt, doc,
docx, xlsx, zip`; parola uzunluğu 8–72 karakter; token ömrü varsayılan 60 dk.

---

## 7. Mimari

### Katmanlı mimari

```
HTTP → [Filter chain: JWT auth] → Controller → Service → Repository → Postgres
                                        │
                                        └→ yan servisler (scan, mail outbox, audit)
```

- **Controller** (`*Controller`): sadece HTTP↔DTO dönüşümü ve yetki anotasyonu. İş mantığı yok.
- **Service** (`*Service`): tüm iş kuralları + `@Transactional` sınırları. Güvenlik kararları
  (ownership, burn, expiry) burada.
- **Repository** (`*Repository`): Spring Data arayüzleri; özel sorgular JPQL ile.
- **Entity**: JPA tabloları (bkz. §12).

### Paket yapısı (`org.example.secshare`)

| Paket | Sorumluluk |
|-------|-----------|
| `auth` | JWT üretimi/doğrulama (`JwtService`), login/register (`AuthService`/`AuthController`), `SecurityConfig`, `LoginRateLimiter`, `JwtAuthenticationFilter`, `AdminSeeder` |
| `auth.security` / `auth.dto` | `UserPrincipal`, istek/yanıt DTO'ları |
| `user` | `User` entity ve repository |
| `file` | Dosya yükleme/indirme (`FileService`/`FileController`), paylaşım (`FileShareService`: public link + user grant + audience), indirme denetimi (`DownloadAuditService`), temizlik reaper'ı (`ShareCleanupService`), public token yolu (`PublicShareController`), `/s/{token}` sayfası (`SharePageController`) |
| `file.scan` | Tarama soyutlaması: `FileScanner`, `BuiltInFileScanner`, `ClamAvScanner`, `FileScanService` |
| `file.dto` | Dosya/paylaşım DTO'ları |
| `mail` | Dayanıklı/retry eden SMTP outbox (`EmailOutbox`, `OutboxMailSender`) |
| `config` | `DatabaseConfig` (esnek `DATABASE_URL` parse), `HttpRequestUtils` |
| kök | `SecshareApplication`, `Health/Info/TestController` |

### İstek güvenlik hattı

1. **`SecurityConfig`**: stateless (session yok), CSRF kapalı (Bearer token → CSRF yüzeyi
   yok). Public uçlar açık, `/api/files/all` sadece `ADMIN`, geri kalan her şey
   `authenticated()`. `@EnableMethodSecurity` açık.
2. **`JwtAuthenticationFilter`**: `Authorization: Bearer <jwt>` başlığını okur, imzayı/süreyi
   doğrular, `UserPrincipal(userId, email)` + rolleri `SecurityContext`'e koyar. Token
   yoksa/geçersizse **sessizce anonim** devam eder; korumalı uç yine 401/403 verir (fail-closed).
3. **`JwtService`**: HS256; secret base64 çözülünce **≥32 bayt** değilse uygulama başlamayı
   reddeder. Token içinde `sub`=userId, `email`, `roles`, `exp`.

> **Neden JWT?** Stateless; her istekte DB'ye kimlik sorgusu gerekmez. **Bedeli:** sunucu
> tarafı iptal yoktur — çalınan token süresi dolana kadar geçerli (bkz. §15).

---

## 8. Çekirdek akışlar

**Kayıt** (`AuthService.register`): `@Valid` ile e-posta formatı + parola 8–72 karakter
doğrulanır; e-posta zaten varsa 409; yoksa `User` (UUID id, küçük harf e-posta, BCrypt
hash, rol `USER`) kaydedilir → 201. Düz parola asla saklanmaz.

**Giriş** (`AuthService.login`): e-posta ile kullanıcı bulunur, `passwordEncoder.matches`
ile karşılaştırılır. "Kullanıcı yok" ve "parola yanlış" **aynı 401'i** döner (hangi
e-postaların kayıtlı olduğunu sızdırmamak için). Doğruysa JWT üretilir.

**Upload** (`FileService.upload`): sıra **bilinçlidir** — boş mu? → uzantı allowlist →
boyut limiti → **belleğe oku → TARA → sonra diske yaz**. Enfekte dosya hiçbir zaman kalıcı
olmaz. Path traversal koruması: hedef yol `baseStoragePath.resolve(...).normalize()` sonrası
`startsWith(baseStoragePath)` ile doğrulanır. Diskteki ad = `<uuid>.<ext>` (ad çakışması ve
path traversal engeli); orijinal ad DB'de tutulur, indirmede geri verilir.

**Share oluşturma** (`FileShareService.createShare`): her tip `getOwnedFileOrThrow` ile
**sahiplik doğrulanarak** başlar (IDOR yok). Tipe göre `configureLink` /
`configureUserGrant` / `configureAudience`. Tüm token'lar `SecureRandom` URL-safe base64.

**Download — public token** (`resolvePublicDownload`): önce LINK token'ı, yoksa audience
üye token'ı denenir. Kimlik yok; **token = yetki**. Şifre/expiry/limit kontrol edilir.

**Download — authenticated** (`FileController`): `getAccessibleFileOrThrow` erişimi belirler —
**owner** VEYA aktif **USER grant** VEYA **audience üyeliği** (JWT email claim +
`emailVerified`). Non-owner erişimde doğrulanmış e-posta şartı, "başkasının adresini
kaydedip dosyasını alma" IDOR'unu kapatır.

**Expire olmuş ama indirilmemiş burn linkleri** (`ShareCleanupService`): indirme yolu
"indirilince imha"yı garanti eder; hiç indirilmeden süresi dolan burn linkinin byte'ları
diskte kalmasın diye zamanlanmış reaper (`@Scheduled`, varsayılan 60sn) bunları purge eder.

---

## 9. Burn-after-reading & atomiklik ⭐

**Problem:** "Bir kez indirilince yok olsun" garantisi, iki eşzamanlı istekte çöküyordu —
ikisi de "henüz imha olmamış" görüp dosyayı indiriyordu (race condition, CWE-362/367). Kök
neden: "önce oku-kontrol et, sonra işaretle" arasında kilit olmaması.

Çözüm PostgreSQL'in satır kilidine dayanır ve **üç çağrı yolunda** uygulanır:

| Yol | Mekanizma |
|-----|-----------|
| Public link | Atomik koşullu UPDATE `claimDownload` (`downloadCount++`, limit dolunca `revoked=true`, `WHERE revoked=false AND downloadCount<max`). `affectedRows==1` kazanan, `0` kaybeden → `410` |
| Audience | `claimFirstOpen`/`incrementOpenedCount` sayaç UPDATE + `claimRevoke` koşullu revoke. FIRST'te kaybeden `410` |
| Authenticated USER-grant | `lockActiveShare` (`@Lock(PESSIMISTIC_WRITE)` = `SELECT ... FOR UPDATE`); eşzamanlı açılışlar satır kilidinde serileşir |

**Ortak prensip:** terminal indirmeyi *tam bir* çağrı kazanır, kaybeden reddedilir. **Byte
servisi:** burn'de bytes önce belleğe alınır, dosya imha edilir, sonra yanıtlanır — böylece
"imha" yanıt öncesi kesinleşir. Byte purge işlemi transaction commit'inden sonra yapılır;
DB tutarlılığı dosya I/O hatasına bağlanmaz.

> Bu mantık şu an 3 yere kopyalanmış (DRY ihlali) ve bir refactor adayı — bkz. §15.

---

## 10. Güvenlik tasarım kararları

| Karar | Neden | Nerede |
|-------|-------|--------|
| JWT HS256, secret ≥32B zorunlu | Stateless auth; zayıf anahtar engeli | `JwtService` |
| BCrypt cost 12 | Yavaş hash, brute-force maliyeti | `SecurityConfig.passwordEncoder` |
| Login brute-force sınırlama | Credential-stuffing yavaşlatma | `LoginRateLimiter` |
| Login'de bilgi sızdırmama | "kullanıcı yok" = "parola yanlış" = 401 | `AuthService.login` |
| E-posta doğrulama non-owner erişimde şart | "adresi kaydet, başkasının dosyasını al" IDOR'unu kapatır | `getAccessibleFileOrThrow` |
| Public erişim capability (token) | Kimlik yok; token tahmin edilemez (`SecureRandom`) | token üretimi |
| Expiry+limit+revoke = `isActive()` tek kapı | Tutarlı yaşam döngüsü | `FileShare.isActive` |
| Atomik claim / pessimistic lock | Burn-after-reading yarışını kapatır | §9 |
| Scan-before-persist | Enfekte dosya hiç kalıcı olmaz | `FileService.upload` |
| Disk adı = UUID | Path traversal + ad çakışması engeli | `FileService` |
| Soft-delete (`deleted` flag) | Audit izi korunur; byte'lar diskten gerçekten silinir | `SharedFile`, `purge` |
| CSRF kapalı | Bearer token (cookie değil) → CSRF yüzeyi yok | `SecurityConfig` |
| DB portu dışarı kapalı, app sadece localhost | Saldırı yüzeyini daraltır | `docker-compose.yml` |

### Kimlik doğrulama gerektirmeyen (public) uçlar

`/health`, `/healthz`, `/api/auth/{register,login,verify,logout}`, `/api/info`,
`/api/public/shares/**`, statik sayfalar (`/`, `/index.html`, `/guide.html`, `/share.html`),
`/s/**`, statik varlıklar, `/error`. Bunun dışındaki her şey kimlik doğrulama ister.
`/api/files/all` yalnızca `ROLE_ADMIN`.

---

## 11. HTTP API

Temel adres: `http://localhost:8080` · Kimlik başlığı: `Authorization: Bearer <accessToken>`

### Auth — `/api/auth`
| Metot | Yol | Auth | Açıklama |
|-------|-----|------|----------|
| POST | `/register` | ✗ | Kayıt. Gövde `{email, password}` → 201 |
| POST | `/login` | ✗ | Giriş → `{accessToken}` |
| POST | `/logout` | ✗ | Çıkış |
| GET | `/verify` | ✗ | E-posta doğrulama (token ile) |
| POST | `/resend-verification` | ✓ | Doğrulama e-postasını yeniden gönder |
| GET | `/me` | ✓ | Mevcut kullanıcı bilgisi (id, email, roller) |

### Dosyalar — `/api/files`
| Metot | Yol | Auth | Açıklama |
|-------|-----|------|----------|
| POST | `/upload` | ✓ | `multipart` `file` alanı ile yükle (taranır) |
| GET | `/` | ✓ | Kendi dosyalarını listele |
| GET | `/{id}` | ✓ | Dosya indir (sahip/erişimli) |
| DELETE | `/{id}` | ✓ | Dosya sil (sahip) → 204 |
| GET | `/all` | ✓ ADMIN | Tüm dosyalar |

### Paylaşımlar — `/api/files`
| Metot | Yol | Auth | Açıklama |
|-------|-----|------|----------|
| POST | `/{id}/shares` | ✓ | Paylaşım oluştur (`LINK` / `USER` / `AUDIENCE`) |
| GET | `/{id}/shares` | ✓ | Dosyanın paylaşımları |
| DELETE | `/shares/{shareId}` | ✓ | Paylaşımı iptal et (revoke) |
| GET | `/{id}/downloads` | ✓ | İndirme denetim kaydı |
| GET | `/shares/{shareId}/members` | ✓ | Audience üyeleri |
| GET | `/shared-with-me` | ✓ | Benimle paylaşılanlar |

### Public paylaşım — `/api/public/shares` (auth yok)
| Metot | Yol | Açıklama |
|-------|-----|----------|
| GET | `/{token}` | Paylaşım meta verisi (ad, boyut, parola gerekli mi, süre) |
| POST | `/{token}/download` | İndir (gerekiyorsa gövdede parola ile) |

### Sayfalar & yardımcılar
| Metot | Yol | Auth | Açıklama |
|-------|-----|------|----------|
| GET | `/s/{token}` | ✗ | Sunucu tarafında render edilen paylaşım sayfası (HTML) |
| GET | `/hello` | ✓ | Kimlik testi → `Hello <email>` |
| GET | `/api/info` | ✗ | API'nin makine-okunur tanıtımı |
| GET | `/health`, `/healthz` | ✗ | Sağlık kontrolü → `{"status":"ok"}` |

### Örnek gövdeler & HTTP kodları

```json
// RegisterRequest / LoginRequest
{ "email": "demo@example.com", "password": "password123" }
// AuthResponse (login)
{ "accessToken": "eyJhbGciOi..." }
```

| Kod | Anlamı |
|-----|--------|
| 201 | Kayıt başarılı |
| 204 | Silme başarılı (içerik yok) |
| 400 | Hatalı istek (boş/izinsiz dosya, kısa parola, geçersiz e-posta) |
| 401 | Yanlış e-posta/parola (login) |
| 403 | Token yok/geçersiz veya başkasının dosyası |
| 404 | Kaynak bulunamadı |
| 409 | E-posta zaten kayıtlı |
| 410 | Burn/limit dolmuş link (artık geçersiz) |
| 413 | Dosya 50 MB'tan büyük |

---

## 12. Veri modeli

```
User 1──* SharedFile 1──* FileShare *──1 Audience 1──* AudienceMember
                              │
                              *──1 User (recipient, sadece USER tipi)
         DownloadAudit *──1 FileShare        EmailOutbox (bağımsız kuyruk)
```

Entity'ler: `User`, `SharedFile`, `FileShare`, `Audience`, `AudienceMember`,
`DownloadAudit`, `EmailOutbox`. Enum'lar: `ShareType` (LINK/USER/AUDIENCE),
`BurnMode` (NONE/FIRST/ALL), `ScanStatus`, `DownloadSource`, `EmailStatus`.

- **`users`** — `email` (unique), `passwordHash` (bcrypt), `roles` (virgüllü string),
  `emailVerified` + `verificationToken` + `verificationExpiresAt`.
- **`files`** (`SharedFile`) — `owner`, `originalFilename`, `storageFilename`
  (`<uuid>.<ext>`, unique), `contentType`, `sizeBytes`, `deleted` (soft-delete), `scanStatus`.
- **`file_shares`** (`FileShare`) — tek tablo **üç paylaşım tipini** birleştirir. LINK:
  `token`, `passwordHash`, `expiresAt`, `maxDownloads`, `downloadCount`, `burnAfterAccess`.
  USER: `recipient`. AUDIENCE: `audience`. Ortak: `burnMode`, `revoked`, `notifyOnDownload`.
  *(Karar: üç tip aynı yaşam döngüsünü paylaşır; tek tablo sorguyu sadeleştirir, bedeli null
  alanlar.)*
- **`audiences`** + **`audience_members`** — büyük grup paylaşımı. `Audience` sayaç tutar
  (`memberCount`, `openedCount`); `AudienceMember` her alıcı için `token`, `openedAt`,
  `downloadCount`; `(audience_id, email)` unique. *(Sayaç denormalizasyonu: ALL-modu burn'de
  "herkes açtı mı?"yı O(1) yanıtlamak için; `batch_size=200` ile binlerce alıcıya ölçeklenir.)*

---

## 13. Testler

```bash
./mvnw test
```

- Birim testleri (`JwtServiceTest`) + tam yığın E2E testleri (`src/test/.../e2e`) + ödev
  güvenlik testleri (`tests/security`, pom'da ek test-source olarak kayıtlı).
- E2E testleri **Testcontainers** ile gerçek Postgres kaldırır → **Docker daemon açık olmalı**.
  Burn yarışı gibi DB-kilidine bağlı davranış ancak gerçek Postgres'te doğrulanabilir (H2 yetmez).
- Concurrency testleri: `CountDownLatch` ile N thread aynı anda bırakılır, "tam 1 adet 2xx"
  assert edilir (`FileShareE2ETest`).
- `pom.xml` surefire'da `api.version=1.44` pinlenmiştir (Docker Engine 25+ eski API'yi
  düşürdüğü için gerekli).

---

## 14. Dağıtım (deployment) & CI/CD

- **Dockerfile:** çok aşamalı (Temurin 17 JDK ile derle → JRE Alpine ile çalıştır).
- **GitHub Actions** (`.github/workflows/deploy.yml`): `main`'e her push'ta `appleboy/ssh-action`
  ile Oracle Cloud sunucusuna SSH bağlanır, `git reset --hard origin/main` ile eşitler,
  `docker compose up -d --build` ile yeniden başlatır. Gerekli secrets: `SSH_HOST`,
  `SSH_PRIVATE_KEY`. Ayrıca `security.yml` güvenlik iş akışı vardır.
- **Render** (`render.yaml` + `RENDER_MANUAL_SETUP.md`): alternatif hedef; Docker imajı +
  yönetilen PostgreSQL, `JWT_SECRET` Render tarafından üretilir.
- **Önyüz:** DuckDNS (`sec-share.duckdns.org`) + Nginx (HTTPS/TLS sonlandırma). Canlı demo:
  <https://sec-share.duckdns.org>

---

## 15. Bilinen tasarım borçları

Dürüstlük bölümü (demo'da "zayıf yanlar" sorulursa):

1. **At-rest şifreleme yok** — dosyalar diske düz metin (`IMPROVEMENTS.md` #2).
2. **Tarama dar** — zip/office/txt içerik denetlenmez; scanner tüm dosyayı belleğe alır
   (bellek-DoS yüzeyi) (`IMPROVEMENTS.md` #5).
3. **JWT iptal yok** — çalınan token expiry'ye kadar geçerli.
4. **Burn mantığı 3 kopya** — refactor adayı (§9); MISS-02'nin kök nedeni
   (`security/w01/misses.md`).
5. **ALL-modu burn-timing edge** — iki alıcının eşzamanlı *son* açılışında burn ertelenebilir
   (çift-servis değil; dosya imha edilmeden kalabilir).
6. **Content-Disposition filename sanitize edilmiyor** — header injection (düşük).

---

## 16. Sorun giderme

- **Uygulama başlamıyor + "JWT secret must be at least 32 bytes":** `JWT_SECRET` zayıf.
  `openssl rand -base64 32` ile yeniden üret.
- **Uygulama başlamıyor / DB hatası:** `docker compose logs db` ve `... app`'e bak. DB
  `Up (healthy)` olmadan app başlamaz.
- **Upload 400 dönüyor:** Uzantı allowlist'te mi? (`pdf, png, jpg, jpeg, txt, doc, docx,
  xlsx, zip`), dosya boş olmamalı ve taramayı geçmeli (EICAR gibi test imzası 400 ile reddedilir).
- **İstek 403 dönüyor:** Token eksik/süresi geçmiş olabilir; tekrar giriş yap.
- **Port çakışması:** 8080 veya 5432 doluysa `docker-compose.yml`'de port eşlemesini değiştir.

---

## 17. İlgili belgeler

| Dosya | İçerik |
|-------|--------|
| `README.md` | Ürün tanıtımı, özellikler |
| `security/SECURITY_CYCLE.md` | Haftalık güvenlik döngüsü süreci |
| `security/SECURITY_WRITEUP.md` | Güvenlik yazısı |
| `IMPROVEMENTS.md` | İyileştirme/residual risk listesi (güvenlik kayıtlarınca atıf alır) |
| `docs/hw1..3.md`, `tests/security/` | Ödev zafiyet/fix dökümanları ve exploit testleri |
