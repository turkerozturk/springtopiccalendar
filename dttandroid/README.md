# DTT Mobile

Android 8.0 ve üzeri telefon ve tabletler için çevrimdışı DailyTopicTracker istemcisi.
Uygulamayı kullanmak için önce bir DTT sunucusundan konu listesini alın.
Daha sonra internet ve bilgisayar kapalıyken de çalışabilirsiniz. **Not** sekmesini ilk bağlantıdan önce de kullanabilirsiniz.

### Dil ve güncelleme

DTT Mobile 0.2.0 ilk açılışta İngilizce kullanır. **Settings → App language → Türkçe** ile dili değiştirebilirsiniz.
İngilizceye dönmek için **Ayarlar → Uygulama dili → English** seçin. İki dil de çevrimdışı kullanılabilir.
Seçim bu cihazdaki tüm profillerde, uyarılarda ve bildirimlerde geçerlidir. Konu adları ve notlar korunur.
**Web** sekmesindeki sayfalar sunucunun dilini, sistem izin ekranları telefonun dilini kullanır.

Mevcut sürümün üzerine aynı paket adı ve imzalama anahtarıyla kurun. Android 8 cihazınızda eski sürüm
açılmasa bile uygulamayı kaldırmayın ve verilerini temizlemeyin. Kayıtlı konu listesi okunamazsa
**Today → Get topics** veya **Bugün → Konuları al** ile çevrimiçi olarak yenileyin. Bu işlem normal
eşitlemeyi de çalıştırır. Önceki liste ancak yeni liste kaydedilince değiştirilir. Profilin kendisi
açılamıyorsa kilidi açıp **Try again / Tekrar dene** düğmesine basın. Sorun sürerse kişisel verileri
paylaşmadan ekrandaki tanı kodunu iletebilirsiniz.

## 1. Sunucuyu hazırlayın

Uygulamada mobil API'si bulunan sunucu sürümünü kullanın. Mevcut DTT'yi kapatın. Önce SQLite dosyanızı ve eklerinizin bulunduğu klasörleri yedekleyin.
Yeni sunucu açılırken Flyway V63 ile veritabanı kimliği ve tekrar deneme kayıtları için iki küçük tablo oluşturur.

Depo kökünde PowerShell açın ve sunucuyu derleyin.

```powershell
.\mvnw.cmd clean package
```

Mevcut kurulumda kullanacaksanız yeni JAR'ı eski JAR'ın yerine koyun.
Önce ayrı bir klasörde ve bir deneme veritabanında kontrol etmek için aşağıdaki komutları kullanabilirsiniz.

```powershell
$demo = Join-Path $env:LOCALAPPDATA 'DTT-Android-Test'
New-Item -ItemType Directory -Force -Path $demo | Out-Null
Copy-Item .\dailytopictracker\target\daily-topic-tracker.jar $demo
Set-Location $demo
```

### Mobil anahtar

Aşağıdaki komutlar Windows PowerShell 5.1 ve PowerShell 7 ile çalışır.
Yalnızca ilk kurulumda veya anahtarı değiştirmek istediğinizde çalıştırın.

```powershell
$bytes = New-Object byte[] 32
$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$rng.Dispose()
$env:DTT_MOBILE_TOKEN = [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+','-').Replace('/','_')
[Environment]::SetEnvironmentVariable('DTT_MOBILE_TOKEN', $env:DTT_MOBILE_TOKEN, 'User')
$env:DTT_MOBILE_TOKEN
```

Son satırda görünen değeri telefondaki **DTT_MOBILE_TOKEN** alanına girin. Başına Bearer yazmayın.
Bu değer mobil API üzerinden okuma, değiştirme ve silme yetkisi verir. Kimseyle paylaşmayın, Git'e eklemeyin.
Kullanıcı ortam değişkeni Windows hesabınızdaki süreçler tarafından okunabilir. Birden çok bağımsız sunucu için ayrı anahtarlar kullanın.
Açık olan launcher'ı kapatıp yeni ortamı alan bir süreçten başlatın.
Geçerli bir anahtar yoksa mobil API kapalıdır. SweetCherry anahtarı bağımsızdır.

Anahtarı daha sonra aynı kullanıcıda görmek için yeni bir PowerShell penceresinde aşağıdaki komutu kullanın.

```powershell
[Environment]::GetEnvironmentVariable('DTT_MOBILE_TOKEN','User')
```

### A. İlk deneme için USB

JAR'ın bulunduğu klasörde aşağıdaki komutu çalıştırın. Buradaki `test.db` yeni bir deneme veritabanıdır.
Mevcut kurulumda gerçek dosyanızın adını kullanın.

```powershell
java -jar .\daily-topic-tracker.jar test.db --app.ssl.enabled=false --server.address=127.0.0.1 --server.http.port=8081
```

Bilgisayardan http://127.0.0.1:8081 adresine gidin. Boş veritabanında bir grup, kategori ve iki konu oluşturun.
USB hata ayıklamayı etkinleştirin, telefonun kilidini açın ve bilgisayarın bağlantı isteğini onaylayın.
Ayrı bir PowerShell penceresinde çalıştırın. SDK farklı bir klasördeyse yolu değiştirin.

```powershell
$adb = Join-Path $env:LOCALAPPDATA 'Android\Sdk\platform-tools\adb.exe'
& $adb devices
& $adb reverse tcp:8081 tcp:8081
```

Telefonda da `http://127.0.0.1:8081` kullanın. USB kablosunu yeniden bağladığınızda reverse komutunu tekrarlamak gerekebilir.
Bu yöntemde DTT yalnızca bilgisayardaki yerel arayüzü dinler. Test bittikten sonra geçidi kaldırabilirsiniz.

```powershell
& $adb reverse --remove tcp:8081
```

### B. Yerel ağda HTTP

Önce aynı sunucunun çalışan örneğini kapatın. Bilgisayarınızın özel IPv4 adresini bulun.

```powershell
Get-NetIPAddress -AddressFamily IPv4 | Select-Object InterfaceAlias,IPAddress
```

Aşağıdaki IP örneğini bilgisayarınızın gerçek Wi-Fi veya Ethernet adresiyle değiştirin.
Ağa açmadan önce varsayılan web parolasını değiştirin. Örnekte PowerShell, web parolasını o sunucu süreci için sorar.

```powershell
$ip = '192.168.1.20'
$cred = Get-Credential -UserName 'admin' -Message 'DTT web oturumu için güçlü bir parola belirleyin'
if ($null -eq $cred) { throw 'İptal edildi' }
$env:SPRING_SECURITY_USER_PASSWORD = '{noop}' + $cred.GetNetworkCredential().Password
java -jar .\daily-topic-tracker.jar test.db --app.ssl.enabled=false --server.address=$ip --server.http.port=8081
```

Kalıcı launcher ayarı için mevcut `application.properties` dosyasında `server.address`, `server.http.port` ve `app.ssl.enabled` değerlerini ayarlayın.
Web parolasını da kalıcı ve özel bir ayarla koruyun. Örnekteki parola yalnızca açık PowerShell oturumunun ortamındadır.
DTT yalnızca bu IP'yi dinliyorsa PC'deki tarayıcıda ve SweetCherry bağlantısında da bu adresi kullanmanız gerekir.
Windows Güvenlik Duvarı'nda gerekirse 8081 TCP'yi yalnızca Özel ağ ve telefonun IP'si için açın. Modemden internete yönlendirmeyin.

Telefonda örneğin `http://192.168.1.20:8081` girin ve **yerel HTTP** kutusunu işaretleyin.
HTTP açık metindir. Aynı ağda trafiği izleyebilen biri anahtarı, web parolasını, ekleri ve notları ele geçirebilir veya değiştirebilir.
HTTP'de otomatik eşitlemeyi yalnızca bağlantıyı kontrol edebildiğinizde açın. Başka bir ağ aynı özel IP'yi kullanabilir.
Veritabanı kimliği yanlış veritabanına yazmayı önler. HTTP ile anahtarın ağda görülmesini önleyemez.

#### Windows'ta bağlantı testi 404 verirse

**Bağlantıyı test et** yalnızca `GET /api/mobile/v1/info` çağrısı yapar. Henüz konu gerekmez.
HTTP izni kapalıyken telefon bu adrese istek göndermez. `server.address=0.0.0.0` kullanıyorsanız
telefonda bilgisayarın yerel IPv4 adresini, bilgisayardaki testte `127.0.0.1` kullanın.
Sunucu yalnızca belirli bir ağ adresini dinliyorsa aşağıdaki adreste de o IP'yi kullanın.

DTT çalışırken PowerShell'de anahtarsız kontrol yapın.

```powershell
curl.exe --noproxy "*" -i http://127.0.0.1:8081/api/mobile/v1/info
```

- **401** ve `WWW-Authenticate: Bearer` beklenen sonuçtur. Mobil API açık. Telefondaki test 401 veriyorsa mobil anahtarı kontrol edin.
- **404** ve boş yanıt, sunucunun geçerli bir mobil anahtar görmediğine işaret eder. Başlangıç günlüğünde `Mobile API disabled` satırı eksik veya geçersiz ayarı belirtir.
- HTML veya giriş sayfasına yönlendirme alırsanız adresi, portu ve çalışan JAR sürümünü kontrol edin.

Launcher'da DTT'yi durdurun, ardından launcher'ı tamamen kapatın. Açık launcher yeni ortam
değişkenini almamış olabilir. **Kullandığınız LaunchDTT.exe'nin klasöründe** PowerShell açın.
Aşağıdaki blok kayıtlı anahtarı ekrana yazmadan aynı oturuma yükler ve launcher'ı başlatır.

```powershell
& {
    $key = [Environment]::GetEnvironmentVariable('DTT_MOBILE_TOKEN', 'User')
    if (!$key) { $key = $env:DTT_MOBILE_TOKEN }
    if (!$key -or $key -cnotmatch '\A[A-Za-z0-9_-]{32,256}\z') {
        throw 'DTT_MOBILE_TOKEN eksik veya geçersiz. Mobil anahtar ayarını kontrol edin.'
    }
    $env:DTT_MOBILE_TOKEN = $key
    Start-Process .\LaunchDTT.exe
}
```

Her zamanki veritabanınızı seçip **Start** düğmesine basın. `Mobile API enabled` satırını
ve anahtarsız kontrolde 401 yanıtını bekleyin. Telefonda yeniden bağlantıyı test edin.
404 sürerse JDK bulunan bilgisayarda aynı klasörde şu kontrolü yapın.

```powershell
jar tf daily-topic-tracker.jar | Select-String -SimpleMatch 'com/turkerozturk/dtt/mobile/MobileController.class'
```

Komut hatasız bitip hiç satır döndürmezse bu JAR mobil API'yi içermiyor. Sunucuyu kapatıp
güncel derlemedeki `dailytopictracker\target\daily-topic-tracker.jar` dosyasını kullandığınız
klasöre kopyalayın. Yerel `application.properties` dosyanızı koruyun. IDE kullanıyorsanız
aynı ortam değişkeninin DTT'yi çalıştıran süreçte de tanımlı olduğunu doğrulayın.

### C. Uzak sunucu

Geçerli, telefonda güvenilen ve sunucunun adıyla eşleşen bir sertifika üzerinden HTTPS kullanın.
Örneğin `https://dtt.example.org` veya `https://dtt.example.org:8443`. Android'in güvenmediği kendinden imzalı sertifika kabul edilmez.
Yönlendirme yapan bir adres veya alt dizin yerine doğrudan DTT'nin kök adresini girin.
Mobil API'ye ait özel HTTP başlıkları ters vekil üzerinden iletilmelidir.

## 2. Android Studio ve telefon

1. Android Studio'da **File → Open** ile depo içindeki **dttandroid** klasörünü açın. Maven projeleri ayrı kalır.
2. SDK Manager'dan Android SDK Platform 35, Build-Tools 35.0.0 ve Platform-Tools kurun.
3. Gradle JDK olarak JDK 17 seçin. Proje Gradle Wrapper 8.10.2 ve Android Gradle Plugin 8.7.3 kullanıyor.
4. Gradle Sync tamamlanınca üstte **app** ve USB cihazını seçin. **Run** ile yükleyin.
5. Güncellemelerde aynı bilgisayarı ve imzalama anahtarını kullanın. Uygulamayı kaldırmak, eşitlenmemiş kayıtları ve yerel notu siler.

PowerShell alternatifi için depo kökünden başlayın. İlk kurulumda bağımlılıkların indirilmesi için internet gerekir.

```powershell
Set-Location .\dttandroid
$env:ANDROID_HOME = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
.\gradlew.bat clean assembleDebug testDebugUnitTest lintDebug
.\gradlew.bat installDebug
```

APK yolu `app\build\outputs\apk\debug\app-debug.apk`. Fiziksel cihaz bağlı olmadan da ilk komut çalışır.
Testlerde kullanılan Robolectric, Android 8 ve 15 için ek dosyalar indirir. Uygulamanın çalışma zamanında bu test bağımlılıkları yoktur.
Debug kurulum geliştirme içindir. Kalıcı özel veriler için Android Studio'dan kendi anahtarınızla imzalı APK üretin ve anahtarı saklayın.
İmza değiştirmeden önce bekleyen kayıtları eşitleyin ve yerel notunuzu ayrıca saklayın.

### Ayrı deneme APK'sı

İlk deneme için `DTT Trial` uygulamasının paket adı `com.turkerozturk.dtt.mobile.trial` olur.
Normal `DTT Mobile` uygulamasına geçerken yerel not, bekleyen işlemler ve anahtarlar taşınmaz.
Deneme APK'sı debug imzalıdır. Ayrı bir test veritabanı ve test anahtarı kullanın.
Sunucuya bağlandığında gerçek yazma ve silme işlemleri yapar.
Deneme paketini kendiniz derlemek için Android klasöründe çalıştırın.

```powershell
.\gradlew.bat -Ptrial assembleDebug
```

Bu komut da aynı çıktı yolunu kullanır. Kalıcı kullanım için `-Ptrial` olmadan derleyin.

## 3. İlk bağlantı ve günlük kullanım

1. **Ayarlar → Sunucu ekle** üzerinden profil adını, adresi ve anahtarı girin. **Bağlantıyı test et** ve **Kaydet ve al** düğmelerini kullanın.
2. **Konular** ekranında grupları, kategorileri ve konu sayısını kontrol edin. **Listeleri yenile** ile yeni konuları alabilirsiniz. Telefonun çevrimdışı kataloğu sunucudaki tüm grupları içerir.
3. **Bugün → ＋ Kayıt** ile konu seçin. Süresiz bir kayıt oluşturup tamamlandı işaretleyebilirsiniz.
   Konu kartından durumu, notu ve toplam süreyi düzenleyebilir, kaydı silebilir veya dosya ekleyebilirsiniz.
4. **Süre ekle** ile birden fazla konu seçin. Eşit payları değiştirmek için dakika veya saat:dakika:saniye girin.
   30 dakika için `30` veya `00:30:00` girin. Aralıklar seçim sırasına göre yerleştirilir.
   30 dakikanın 20 dakikasını kaydederseniz kalan 10 dakika ve ekranda geçen süre sayaçta kalır.
   Bir konu kartındaki **＋ Süre** bütün boşta geçen zamanı yalnızca o konuya verir.
5. **Eşitle** bekleyen değişiklikleri gönderir ve bugünün kayıtlarını yeniler. Her profil için ayrı açılan otomatik eşitleme, uygulama açıkken ve Android'in ağ işi çalıştığında devreye girer. USB tünelinde Android ağ olmadığını düşünürse elle eşitleyin.
6. **Web** ekranında DTT'nin web kullanıcısıyla giriş yapın. Uygulama mobil anahtarı tarayıcıya vermez. Profil değişince oturum yeniden açılır. Dış site bağlantıları ve özel tarayıcı izinleri sınırlıdır.
7. **Not** tek bir otomatik kaydedilen düz metin alanıdır. Profiller arasında ortaktır. Mobil API'ye iletilmez.

### Samsung Health adımları

Bu isteğe bağlı özellik başlangıçta kapalıdır. Bu sürüm [Android 14 ve üzerindeki yerleşik Health Connect](https://developer.android.com/health-and-fitness/health-connect/get-started)
aracılığıyla yalnızca Samsung Health kaynaklı adımları okur. Daha eski cihazlarda anahtar devre dışı kalır.

1. Samsung Health'te **Ayarlar → Health Connect → Uygulama izinleri → Samsung Health** bölümünde
   adım verisi yazma iznini açın. [Samsung'un eşitleme rehberine](https://developer.samsung.com/health/health-connect-faq.html) göre uygulamayı tekrar açarak verilerin aktarılmasını bekleyin.
2. DTT Mobile'da **Settings → Samsung Health → Show today’s steps** veya **Ayarlar → Samsung Health → Bugünkü adımları göster** seçeneğini açın. Adım okuma iznini verin.
3. Profilinizde **Today / Bugün** ekranını açın. Adımlar, etkin profilin saat diliminde gece yarısından şimdiye kadar hesaplanır. Karttaki **Refresh / Yenile** ile tekrar okuyun. Diğer uygulamaların adımları toplama katılmaz. Veri gelmediyse iki uygulamanın izinlerini kontrol edin.
4. Seçeneği kapatmak okumayı durdurur. Sistem iznini de kaldırmak için **Manage access / İzinleri yönet** düğmesini kullanın.

Adım sayısı yalnızca ekranda gösterilir. DTT Mobile bunu telefona kaydetmez, entry oluşturmaz ve sunucuya göndermez. Arka planda sağlık verisi okumaz. Telefonun kendi sağlık uygulamaları veriyi kendi ayarlarına göre yönetir.

## 4. Alarm, kayıt güvenliği ve sınırlar

- **Ayarlar → Alarm ayarları** ile süreyi seçin. Android 13 ve üzerinde bildirim iznini verin. Android 12 ve üzerinde kesin alarm erişimini isteğe bağlı açabilirsiniz.
- **Ses ve titreşim** telefonun bildirim kanalı ayarlarını açar. Bildirim sesi, sessiz mod ve Rahatsız Etmeyin ayarları geçerlidir. Hatırlatma bir bildirim sesi çalar ve belirlenen aralıkla yinelenir. Açık kalan bir siren veya TTS yoktur.
- **Turu sustur** bir sonraki süre eklemesine veya sayaç sıfırlamasına kadar sessize alır. Yalnızca seçili profil alarm üretir. Samsung'da gerekirse uygulamayı derin uyku listesinden çıkarın. Güç tasarrufu, Android'in uyku kotaları ve zorla durdurma hatırlatmayı veya arka plan işini geciktirebilir.
- Bugünün sınırı, sunucunun saat diliminde gece yarısıdır. Telefonun tarihi doğru olmalıdır. O ana kadar kaydedilmiş bütün işlemler özgün tarihleriyle korunur. Henüz bir konuya atanmamış dünün süresi bugüne taşınmaz. Telefon sayacı ile masaüstü sayacı bağımsızdır. Aynı zaman aralığını iki cihazdan girerseniz toplamlar artar.
- Bugünkü toplam, kayıt sürelerinin toplamıdır. Çakışan süreler bu toplamda iki kez yer alabilir. Elle toplam düzenlemek mevcut saat aralıklarını yeniden oluşturmaz.
- Bekleyen ekler uygulama alanına şifreli kopyalanır. Sınır dosya başına 8 MiB veya sunucunun daha düşük olan sınırıdır. Başarılı aktarım sonrası telefonun uygulama kopyası silinir. Asıl dosya yerinde kalır. Sunucudaki ekler Web ekranından açılır.
- **Bekleyenler** eski günleri de içerir. Sunucu aynı işlemi tekrar alınca süreyi veya eki ikinci kez eklemez. Farklı cihazlardaki yalnızca süre ekleyen değişiklikler aynı kayda eklenebilir. Çakışan düzenlemelerde iki sürümü inceleyin. **Sunucuyu al** o kaydın bekleyen yerel işlemlerini ve eklerini siler. **Telefonu uygula** bekleyen adımları son sunucu kaydına uygular. Silme de bu adımlardan biri olabilir.
- Şifreli değerler yerel SQLite dosyasındadır. Anahtar Android Keystore'dadır. Otomatik bulut yedekleme ve cihaz aktarımı devre dışı bırakılmıştır. Bu sürümde Google Drive'a manuel yükleme özelliği bulunmaz. Web oturumu verilerini Android WebView yönetir.
- Her veritabanının bir kimliği vardır. Veritabanı dosyasını kopyalamak bu kimliği de kopyalar. Bir kopya ile asıl dosyayı aynı profil altında dönüşümlü kullanmayın.

## 5. Hızlı doğrulama

İki konu oluşturup telefona indirin. Uçak moduna geçin. İlk konuya not ve küçük bir dosya ekleyin, süreyi ikiye bölün.
Uygulamayı kapatıp açın. Bekleyenleri ve Not sekmesini kontrol edin. Bağlantıyı geri getirip iki kez eşitleyin.
DTT'de ilgili günün kayıtlarını ve ek sayısını karşılaştırın. Kilit ekranı için alarmı kısa bir süreye ayarlayıp ekranı kapatın.
Bildirimden susturmayı ve yeni bir kayıtla alarmın tekrar etkinleşmesini deneyin.

- **401** durumunda anahtarı kontrol edin. **404** durumunda sunucu sürümünü, anahtarın sunucuda etkin olduğunu ve konunun hâlâ bulunduğunu kontrol edin.
- **412** veritabanı kimliğinin değiştiğini belirtir. Eski bekleyenleri doğru veritabanına aktarın ve farklı veritabanı için yeni profil açın.
- **423** etkin sayaca karşı korumadır. Masaüstü sayacını durdurup yeniden eşitleyin.

[Android USB bağlantısı](https://developer.android.com/develop/ui/views/layout/webapps/access-local-server) · [Alarm izinleri](https://developer.android.com/develop/background-work/services/alarms) · [Yedekleme kuralları](https://developer.android.com/identity/data/autobackup) · [HTTP riskleri](https://developer.android.com/privacy-and-security/risks/cleartext-communications)
