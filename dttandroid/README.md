# DTT Mobile

Android 8.0 ve üzeri telefon ve tabletler için çevrimdışı DailyTopicTracker istemcisi.
Uygulamayı kullanmak için önce bir DTT sunucusundan konu listesini alın.
Daha sonra internet ve bilgisayar kapalıyken de çalışabilirsiniz. **Not** sekmesini ilk bağlantıdan önce de kullanabilirsiniz.

### İstatistikler

**Bugün** ve **Favoriler** sayfalarının üstündeki renkli pasta simgesi üç yerel raporu açar. Sunucu ve telefonu güncelledikten sonra **Konular → Listeleri yenile** ile etiketleri ve hedef tanımlarını bir kez alın. Sunucuda etiket veya hedef değiştirdiğinizde listeyi yine bu şekilde yenileyin. Normal **Eşitle** günün kayıtlarını ve kayıtlı zaman aralıklarını alır. Raporları açmak, yenilemek veya filtrelemek ağ isteği ya da yeni bir eşitleme işlemi oluşturmaz.

- **Günlük hedefler** etkin hedefleri, ilgili kayıtları ve puanları gösterir. Birden çok etiketi eşleşen bir konu aynı hedefte bir kez sayılır. Üst sınır için devam eden günde henüz puan verilmez.
- **Etiketlere göre süre** her konunun süresini seçili etiketleri arasında eşit paylaştırır. Etikete dokunarak konu paylarını görebilirsiniz. Filtre yalnızca raporu etkiler. Konunun etiketlerini değiştirmek için mevcut konu düzenleyiciyi kullanın.
- **Zaman kapsamı** sunucu saat diliminde gece yarısından raporun açıldığı veya yenilendiği ana kadar kayıtlı aralıkları ve boşlukları gösterir. Aynı dakikayı kaplayan iki etkinlik toplam kapsamı bir kez artırır. Saati bilinmeyen sürelerden aralık üretilmez. Henüz kayda geçmemiş sayaç süreleri ve webdeki özel gün başlangıcı bu görünüme dahil edilmez.

Hesaplar seçili sunucu profilindeki kayıtları bekleyen değişikliklerle birlikte kullanır. Başka cihazdaki değişiklikleri görmek için eşitleyin. Önceki günlere oklarla geçebilirsiniz. Yalnızca cihazda kalan veriler görünür. Eşitleme sonrasında geçmiş günler kısmen veya tamamen kaldırılabildiği için o günler eksik olarak işaretlenir ve toplam puan gösterilmez.

Yeni mobil istemci mevcut katalog isteğiyle etiket adlarını, hedef adlarını, rozetlerini ve kurallarını da alır. Günlük kayıtlara başlangıç ve bitiş zamanları eklenir. Raporlar için konu açıklamalarının tamamı gönderilmez. Şifresiz HTTP kullanıyorsanız bu bilgiler de ağda açık iletilir.

#### Zaman çizelgesini düzeltme

**İstatistikler → Zaman kapsamı** sayfasında bugünkü bir satıra dokunun. Vurgulu satıra süre eklemek için **+**, komşusuna vermek için **−** kullanın. Önce üst veya alt komşuyu seçin. Örneğin 12 dakika banyo ve hemen ardından 1 dakika diş fırçalama kaydınız varsa banyo satırını açın, diş fırçalamayı seçin ve **−1 dk** düğmesine basın. Önizlemede 11 ve 2 dakika görünce kaydedin. Her kayıtta bir ortak sınır değişir.

- **Yukarı taşı** veya **Aşağı taşı** komşu aralıkların sırasını değiştirir. İki süre de korunur. Komşu bir boşluk da olabilir.
- **Boşluğun tamamını kullan** komşu kaydı boşluğa genişletir. Boşluğun yalnızca bir kısmını kullanmak için süre düğmelerini kullanın.
- **Bir konuya ekle** boş bir aralığın, **Başka konuya süre ayır** mevcut bir kaydın başından veya sonundan seçili konunun günlük kaydına süre ekler. Konu sunucudaki listeden seçilir. Her seferinde bir konuya aktarabilirsiniz. Aynı gün o konuda kayıt varsa süresi artar. Yoksa yeni bir kayıt açılır.
- **Kaydın tüm süresini sıfırla** onayla birlikte o kayda ait bütün zaman aralıklarını, elle eklenmiş süreleri ve süre ekleme sayısını temizler. Kayıt, durumu, notları ve ekleri korunur. Başka bir kayıtla çakışmayan zaman boşalır. Önceden sıfırlanan idle saati geri alınmaz.

Görünüm ve önizleme cihazda çalışır. Kaydetmek için güncel sunucuya bağlantı gerekir. Aynı gün bekleyen kayıt varsa önce **Eşitle** ile gönderin. Çalışan ilgili sayaçları durdurun. Çakışan aralıklar arasında aktarım yapılamaz. Mobil rapor gece yarısını kullanır. Özel gün başlangıcının dışında kalan aralıkları webden düzenleyin. Önceki günler telefonda kısmi ve salt okunur kalır.

Kaydetme, iki tarafı aynı sunucu işleminde günceller. Değişiklik çevrimdışı kuyruğa alınmaz. Bağlantı koparsa yeniden denemeden önce **Eşitle** ile sonucu kontrol edin. Webde **/reports/time/coverage → Adjust** ile aynı işlemleri yapabilirsiniz. Webdeki çoklu bölme ve boşluğa kayıt ekleme düğmeleri korunmuştur.

### Konum satırları, konu düzenleme ve konu ekleri

**+ GPS** açık kaydın notunun sonuna tek ölçüm ekler. Ziyaret takibini açmanız gerekmez. Saat, ölçümü yapan cihazın yerel saatidir. Biçim yıl-gün-ay ve 24 saat düzenindedir.

~~~text
gpscoordinates: 2026-28-12 15:45:00 41.036900 28.985000
~~~

**Konumlar** düğmesi nottaki bu satırları listeler. Harita bağlantısını açtığınızda koordinatlar seçilen sağlayıcıya gider. Kaydı kaydedip eşitlediğinizde GPS satırı da diğer notlar gibi sunucuya gider. Webde yeni konum almak için tarayıcıya konum izni verin ve HTTPS veya localhost kullanın. Mevcut satırları okumak için konum izni gerekmez.

Webde **Ayarlar → DTT Mobile · Konu izinleri** bölümünde düzenleme, ek yükleme ve silme ayrı ayrı açılır. İzinler ilk kurulumda kapalıdır ve aynı mobil API anahtarını kullanan bütün cihazlar için geçerlidir. Konu adıyla hızlı oluşturma eskisi gibi kullanılabilir. Şifresiz yerel HTTP kullanıyorsanız konu ayrıntıları, notlar ve ekler ağda açık olarak iletilir.

- **Konular → ✎** ile konu formunu açın. Sunucuda bulunan konular için bağlantı gerekir. Kaydetmeden önce konu değiştiyse eski form reddedilir. Değişikliklerinizi kopyalayıp konuyu yeniden açın.
- Henüz gönderilmeyen konuyu aynı düğmeyle çevrimdışı düzenleyebilirsiniz. İlk kaydı veya onaylanmış konu eki eşitlendiğinde konu bilgileri de gönderilir. Ek alanlar için sunucuda düzenleme izni gerekir. Aynı isimli başka bir konu bulunursa ayrıntılar onun üzerine yazılmaz. Gönderim sonucu belirsizse tekrar eşitleyin.
- Açıklama düz metin olarak düzenlenir. Markdown metni ve sihirbazların tanımadığı satırlar korunur. Kategori, etiketler (her satırda bir tane) ve tahmin günleri düzenlenebilir. #food için 100 gramdaki besinler, #place için enlem, boylam ve yarıçap, #contact için kişi notları girilebilir.
- **Konular → 📎** ile mevcut veya yerel bir konuya çevrimdışı dosya ekleyebilirsiniz. Yeni bir isim aratınca **Yeni konuya dosya ekle** de çıkar. Günlük kayıt açmanız gerekmez. Kayıt ekleri için kayıttaki dosya düğmesini veya kayıt formundaki kaydettikten sonra dosya seçme kutusunu kullanın.
- Silme kalıcıdır. Kaydı, eki veya korunan bağlantıları bulunan konular için silme isteği reddedilir. Diğer cihazlardaki bekleyen kayıtları silmeden önce eşitleyin.

#### Çevrimdışı ekler ve fotoğraflar

- Telefonun kamera uygulamasını açın veya yerel bir dosya seçin. **Kuyruğa ekle** seçilene kadar ek gönderilmez. Konu formunun kaydedilmemiş değişiklikleri ekle birlikte gönderilmez. Aynı konuya birden çok dosya eklemek için ataç düğmesini tekrar kullanın.
- Önizlemeden doğrudan onaylarsanız özgün dosya, varsa EXIF konumu dahil, korunur. **Fotoğrafı düzenle** ile görsel üzerinde sürükleyerek kırpın, ok, çizgi, kutu çizin veya metin girip yerleştirin. Geri alma kırpmayı da kapsar. Önizleme yeni bir JPEG üretir. Kaynak dosya değişmez. Düzenleme için küçültülmüş görsel kullanılır (uzun kenar en fazla 2048 px). Daha düşük bir sınır da seçebilirsiniz. Okuma sınırı 20 MiB, gönderim sınırı dosya başına 8 MiB veya sunucu sınırından küçük olanıdır.
- Konu ekleri cihazda ilgili sunucu profilinde şifreli bekler. **Bekleyenler** üzerinden inceleyebilir ve yerel kuyruktan kaldırabilirsiniz. Bu işlem sunucuya zaten ulaşmış bir eki silmez. Otomatik eşitleme açıksa gönderim kendiliğinden başlayabilir. Kapalıysa **Eşitle** kullanın. Yalnızca idle saatini eşitlemek fotoğrafları göndermez.
- Eşitleme önce taslağı çözer. Sadece isimden oluşan taslak aynı isimde tek bir konu varsa onunla eşleştirilir. Ardından her ek aynı işlem kimliğiyle yeniden denenebilir. Konu oluşturma ve fotoğraf gönderimi ayrıdır. Sunucuda ek izni kapalıysa konu oluşabilir, dosya telefonda bekler. Web ayarlarında konu eklerine izin verip tekrar eşitleyin.

#### Barkod ve QR

Konu açıklamasında veya kayıt notunda **Barkod veya QR tara** ile tek bir kodun fotoğrafını çekin veya görsel seçin. [ZXing Core 3.5.3](https://github.com/zxing/zxing/tree/zxing-3.5.3/core) (Apache License 2.0) telefonda okur. Tarama fotoğrafı ek olarak gönderilmez. Bağlantılar açılmaz. Sonucu kontrol edip **Ekle** ile onaylayın, ardından formu kaydedin. Metin sonuna ayrı bir paragrafta `barcode:` veya `qrcode:` satırı eklenir. Çok satırlı QR içeriğinin satır sonları `\n` olarak gösterilir.

Mobil ve web `#food` sihirbazlarında barkod ayrı bir metin alanıdır. Mobilde bu alanı taramayla da doldurabilirsiniz. Örneğin `barcode 0012345678905` satırı tanımın ilk boş satırından önce tutulur. Baştaki sıfırlar korunur. Barkod kalori hesabına katılmaz.

#### Telefon hangi bilgileri alıyor?

Konuları yenilemek, tam açıklamaları veya etiketleri indirmez. Adlar, numaralar, kategoriler ve gruplar, emoji, öğün etiketleri, 100 g başına besin değerleri ve mekân koordinatları ile yarıçapları telefona gelir. Kayıtların notları ayrıca günlük eşitlemenin parçasıdır. Mevcut bir konunun tam açıklaması, düzenleme izni açıksa o konuyu açarken alınır. Bu izin aynı anahtara sahip tüm cihazlar için geçerlidir. Yerel taslak alanları eşitlenene kadar telefonda saklanır. Hassas bilgileri korumak için şifresiz HTTP bağlantısını ve orijinal fotoğrafların konum bilgilerini dikkate alın.


### Mekân ziyaretleri (isteğe bağlı)

1. Sunucu ile uygulamayı güncelleyin. Webde Taksim gibi bir konunun açıklamasını #place ile başlatın. Mekân düzenleyicisinde koordinatları ve gerekirse yarıçapı kaydedin.

   ~~~text
   #place
   latitude: 41.0369
   longitude: 28.9850
   radius: 100
   ~~~

2. Telefonda konu listesini yenileyin. Mekân koordinatları konu kataloğuna dahildir. Konum izni vermeseniz de katalog eşitlenir. Şifresiz HTTP kullanıyorsanız aktarımda bu bilgilerin ve notların da okunabileceğini göz önünde bulundurun.
3. **Ayarlar → Mekân ziyaretleri** bölümünde hassas konuma izin verin ve cihazın konumunu açın. Takip her telefonda ve sunucu profilinde başlangıçta kapalıdır. Yalnızca yanınızda taşıdığınız cihazda açın. İki telefon aynı ziyareti ayrı ayrı kaydedebilir.
4. **Mekânlar ve takip ayarları** ile izlenecek konuları seçip takibi açın. Başlangıç değerleri 60 saniye, 100 m yarıçap ve en çok 50 m konum hatasıdır. Webdeki yarıçap telefon varsayılanının önüne geçer. Boşsa web haritası örnek olarak 100 m gösterir. Değişikliklerden sonra konuları yenileyin.
5. Kısa ziyaretler için aralığı azaltabilirsiniz. Pil tasarrufu yalnızca ağ sağlayıcısını kullanır. Küçük bir alanda GPS ve daha düşük hata sınırı deneyin. İçerideki ilk güvenilir ölçüm giriş sayılır. Sınırda hata payı nedeniyle geçiş gecikebilir.
6. DTT görünmediğinde devam etmek için arka plan seçeneğini açın ve bildirimlere izin verin. Takibi bildirimden veya ayarlardan durdurabilirsiniz. Konum kapalıysa, izin değiştiyse veya telefon yeniden başladıysa DTT’yi tekrar açıp durumu kontrol edin.

Giriş ve çıkış ayrı ayrı sunucu saat dilimindeki ilgili güne kaydedilir. Zaman damgası yıl-gün-ay sırasındadır. Kesintisiz izlenen ziyarette çıkışın altına saat, dakika ve saniye olarak yaklaşık kalış süresi yazılır. Servis yeniden başlatılırsa veya uzun ölçüm boşluğu varsa süre yazılmaz. Bir ziyaret gece yarısını geçerse süre çıkış günündeki notta görünür. Etkinlik sayacı ve boşta geçen süre değişmez.

Ziyaretler çevrimdışı kuyruğa alınır. Normal eşitlemede sunucu notunun başına eklenir ve durum Tamamlandı olur. İzlemeyi kapatmak sıradaki kayıtları silmez. Ham konum örnekleri kaydedilmez. DTT, ziyaret edilen konunun adını ve zamanını notta saklar.

### Dil ve güncelleme

DTT Mobile 0.7.0 ilk açılışta İngilizce kullanır. **Settings → App language → Türkçe** ile dili değiştirebilirsiniz.
İngilizceye dönmek için **Ayarlar → Uygulama dili → English** seçin. İki dil de çevrimdışı kullanılabilir.
Seçim bu cihazdaki tüm profillerde, uyarılarda ve bildirimlerde geçerlidir. Konu adları ve notlar korunur.
**Web** sekmesindeki sayfalar sunucunun dilini, sistem izin ekranları telefonun dilini kullanır.

Mevcut sürümün üzerine aynı paket adı ve imzalama anahtarıyla kurun. Android 8 cihazınızda eski sürüm
açılmasa bile uygulamayı kaldırmayın ve verilerini temizlemeyin. Kayıtlı konu listesi okunamazsa
**Today → Get topics** veya **Bugün → Konuları al** ile çevrimiçi olarak yenileyin. Bu işlem normal
eşitlemeyi de çalıştırır. Önceki liste ancak yeni liste kaydedilince değiştirilir. Profilin kendisi
açılamıyorsa kilidi açıp **Try again / Tekrar dene** düğmesine basın. Sorun sürerse kişisel verileri
paylaşmadan ekrandaki tanı kodunu iletebilirsiniz.

Android 8.0 veya 8.1’de isimler yerine **Topic #51** gibi numaralar görünüyorsa **Konular → Listeleri yenile** seçin.
Uygulama büyük listeleri sıkıştırıp küçük parçalar halinde şifreler. Yazdıktan sonra her parçayı geri okur ve bütünlüğü
doğrular. Gerekirse daha küçük parçalarla yeniden dener. Önceki biçimdeki okunabilir listeler de desteklenir.
Yeniledikten sonra uygulamayı kapatıp çevrimdışı açarak konu adlarını kontrol edin.

## 1. Sunucuyu hazırlayın

Uygulamada mobil API'si bulunan sunucu sürümünü kullanın. Mevcut DTT'yi kapatın. Önce SQLite dosyanızı ve eklerinizin bulunduğu klasörleri yedekleyin.
Ortak kronometreler için hem sunucuyu hem de telefonları güncelleyin. DTT başlatıcısı açılışta Flyway V64 geçişini uygular. Bu geçiş çalışan kronometrelere ve kayıtlı zaman aralıklarına birer işaret ekler. Eski kayıtlar ile standart ve yalnızca gösterim amaçlı kronometreler önceki davranışlarını korur. Eski sunucu kronometreleri eşitleyemez. Güncellemeden önce yerel kronometre kayıtlarını silmeyin.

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
Testlerde kullanılan Robolectric, Android 8.0, 8.1 ve 15 için ek dosyalar indirir. Uygulamanın çalışma zamanında bu test bağımlılıkları yoktur.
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
7. **Not** taslağı bütün profillerde ortaktır. Taslak telefonunuzda otomatik saklanır. Sunucuya kopya göndermek için **Notu gönder** düğmesine basıp etkin profili kontrol edin.

### Hızlı kayıt ve görünüm

- **Bugün** ekranında tarih satırındaki yukarı okla dar görünümü açabilirsiniz. İlk kurulumda kapalıdır. Seçim bu telefonda hatırlanır. Aşağı okla ayrıntılı özet, sessize alma ve sayaç sıfırlama geri gelir.
- Bugünkü kayıtları konu adıyla süzün. **Kutular** düğmesiyle veya içerik üzerinde yatay kaydırarak tüm konulara geçin. Beş sütunda önce yeni konular görünür. **A–Z** ile alfabetik sıralama seçin. Bir kutuya dokununca o günün kayıt formu açılır. Açık yeşil kayıt var, koyu yeşil tamamlandı anlamındadır.
- **＋ Kayıt** ve **＋ Süre ekle** pencerelerinde **Filtreler** ile yalnız konu adı, adın başından eşleşme ve kategori seçilebilir. Türkçe karakterler sadeleştirilerek de aranır. Filtre ayarları o seçim penceresi için geçerlidir.
- Tam ad yoksa aradığınız adı yazıp **＋ Yeni konu** ile onaylayın. Süre bölüyorsanız yeni konu seçime katılır. İlk kaydı eşitlenene kadar konu telefonda tutulur. Ağ bağlantısı geldiğinde sunucuda aynı isimde tek bir konu varsa kullanılır. Yoksa **Uncategorized** altında oluşturulur. Gerekirse kategori ve grup da oluşturulur. Sunucuda farklı kategorilerde birden fazla tam eşleşme varsa uygulama otomatik seçim yapmaz. **Bekleyenler → Mevcut bir konu seç** ile doğru konuyu seçerek bu taslağın tüm günlerini ve eklerini bağlayabilirsiniz.
- Yeni konunun geçmiş tarihli bekleyen kayıtları ve ekleri de eşitlenir. Diğer telefonlarda listeyi yenilemek için **Konular → Listeleri yenile** kullanın.

### Arama ve SMS kayıtlarından taslak oluşturma

1. Şimşek simgesine uzun basın. **Aramalar ve SMS** ekranında profilin saat dilimine göre günü seçin.
2. Konumu da istiyorsanız kaynağı seçmeden önce konum kutusunu işaretleyin. Uygulama aynı profildeki hızlı taslakların GPS satırları ile mevcut konum izni varsa telefonun son bilinen konumlarını karşılaştırır. Olay saatine en yakın ölçüm en fazla 60 saniye uzaktaysa yaklaşık konum olarak eklenir. Geçmişe dönük konum takibi yapılmaz.
3. **Arama geçmişi** veya **SMS** düğmesine dokunun. İzinler birbirinden bağımsızdır. Android veya yükleyici izni kısıtlarsa o kaynağa erişilemeyebilir. Diğer özellikler için bu izinler gerekmez. Tarih, kaynak veya konum seçimini değiştirmek önizlemedeki seçimleri temizler.
4. İstediğiniz satırları işaretleyip **Taslak oluştur** düğmesine basın. Arama yönü, numarası, varsa telefonda kayıtlı arayan adı ve konuşma süresi veya SMS yönü ve adresi kaydedilir. **SMS içeriğini ekle** açıksa mesaj metni de önizlemeye ve seçtiğiniz taslaklara eklenir. Kapalıyken SMS metni sorgulanmaz. Bu tercih **Ayarlar → Mesajları içe aktarma** ve önizlemede ortaktır, cihazda kalır ve tüm profiller için geçerlidir. Önceden aktarılan SMS kayıtları geriye dönük güncellenmez. Rehber okunmaz. Konuşma süresi notta kalır ve günlük sürelere eklenmez.
5. Taslaklar cihazdaki profile aittir. İsterseniz numaraları düzenleyin. Taslakları bir konuya aktardığınızda bilgiler normal eşitlemeye dahil olur. Aynı cihaz ve profilde daha önce alınmış bir olay yeniden önerilmez. Konuya aktarmadan sildiğiniz taslağı tekrar alabilirsiniz.

Web’de **/trips → Konu ve filtreler → Tüm konular** ile seçtiğiniz günün kayıtlarını bir arada görebilirsiniz. Tarih aralığını ve etiketleri seçebilir, bir konunun geçmişini saat simgesiyle açabilirsiniz. Birden çok etiket seçerseniz en az birini taşıyan konular gösterilir. Her sayfada en fazla 14 kayıtlı gün vardır.

### WhatsApp sohbetinden taslak veya metin arşivi oluşturma

1. **Ayarlar → Dosya paylaşımı → Paylaş menüsünde DTT’yi göster ve WhatsApp içe aktarmayı aç** seçeneğini açın. Cihaz genelinde geçerlidir. SMS metni ve WhatsApp seçeneklerinin ikisi de başlangıçta kapalıdır.
2. WhatsApp sohbetinin menüsünden **Diğer → Sohbeti dışa aktar → Medyasız** seçip **DTT Mobile → WhatsApp sohbetini içe aktar** yolunu izleyin. Etkin profili kontrol edip önizlemeyi onaylayın. Alternatif olarak şimşek simgesine uzun basın ve **WhatsApp · TXT veya ZIP aç** ile kaydettiğiniz dosyayı seçin. UTF-8 TXT veya yalnızca bir TXT içeren ZIP kullanın. Girdi ve açılan içerik ayrı ayrı en çok 8 MiB olabilir. Medya dosyaları aktarılmaz.
3. Sohbetin adını kontrol edin. Gün/ay/yıl varsayılır. ABD biçimindeki metinler için **Ay önce, gün sonra** seçin. Tarih, saat ve gönderenleri önizlemede kontrol edin. Profilin saat dilimi kullanılır. Saniye yoksa 00 kabul edilir. WhatsApp dışa aktarımlarının biçimi değişebilir. Ayrıştırıcı her satırı veya sistem mesajını tanıyamayabilir.
4. Gün seçin ve **Mesajları önizle** ile gönderen ya da metinde arama yapın. Bir sayfa 40 mesaj gösterir. Arama ve sayfa değişse de o günkü seçimleriniz korunur. Tek işlemde en fazla 200 mesajı ayrı taslaklara alabilirsiniz. Aynı cihaz ve profilde yeniden içe aktarırken aynı sohbet adını ve tarih biçimini kullanın. Karşılaştırmada sohbet adı, tarih ve saat, gönderen, metin ve özdeş mesajların tekrar sırası kullanılır.
5. Arşiv için **Tüm TXT dosyasını tek taslak eki olarak sakla** seçeneği ile tüm metni bugüne ait ayrı bir taslağa ekleyebilirsiniz. Bu eylem aramadan ve satır seçiminden bağımsızdır. Dosya profilin ek sınırını da aşmamalıdır. Her onay ayrı bir kopya oluşturur. Konuya aktarmadığınız sürece taslaklar bu cihazda kalır.

DTT bildirimleri dinlemez, WhatsApp hesabına bağlanmaz ve okundu bilgisi göndermez. Metin arşivi WhatsApp’a geri yüklenemez. Dışa aktarılan metin özel bilgiler, doğrulama kodları ve başka kişilerin mesajlarını içerebilir. Konuya aktardığınız taslaklar ve ekler normal eşitlemeye girer. Şifresiz HTTP üzerinden hassas kayıt göndermeyin. Seçenekleri kapatmak önceden kaydedilen içeriği silmez.

### ★ Favoriler

**Bugün → ★** ile favorilerinizi açın. **＋** veya **Ekle** ile birden fazla konuyu arayıp seçin ve kaydedin.
Arama sözcüğünü değiştirdiğinizde önceki seçimler korunur. Bu liste gıdalar dahil tüm konulara erişir.
Bir konunun işaretini kaldırdığınızda konu ve kayıtları korunur. Tüm konuları gösteren **Kutular** görünümü de yerinde durur.

- **Dokunarak** tam adı, kategori yolunu, bugünkü durumu, süreyi ve notun başlangıcını görebilirsiniz. **Süre ekle** onayından sonra boşta geçen sürenin tamamı bu konuya gider. Üstteki sayaç süreyi birden fazla konuya bölmek içindir. **Bitir** ve **Tekrar aç** yalnızca durumu değiştirir. **Düzenle / not** normal kayıt formunu açar. ✓ tamamlanan kaydı, • açık kaydı, ! uyarıyı veya çakışmayı gösterir.
- **Basılı tutarak** kutunun kısa adını, rengini, simgesini ve boyutunu seçin. Kısa ad asıl konu adını değiştirmez. Renk için paletten seçim yapabilir veya #RRGGBB kodu yazabilirsiniz. Yazı rengi zemine göre otomatik seçilir.
- **⚙** ile sütun sayısını (1–8), yazı boyutunu (14–32 sp), arka planı, simgeleri ve sıralamayı ayarlayın. İlk açılışta beyaz zemin, üç sütun, 18 sp ve 1×1 kutular kullanılır. Dar ekranda dokunma alanını korumak için sütun sayısı azalabilir. Adlar satıra sarılır. Gerekirse önce simge gizlenir, hâlâ sığmayan adın sonu üç noktayla kısaltılır.
- **2×2** kutu iki satır ve iki sütun kaplar. **Tam satır** mevcut sütun sayısını izler. **Tam boy** kutulara ayrılan görünür yüksekliği kullanır. İkisini birlikte seçtiğinizde diğer kutulara kaydırarak ulaşabilirsiniz. Yerleşim sırayla ilk uygun boşluğu seçer. Daha küçük kutular daha önceki satırlarda kalan boşluklara yerleşebilir.
- **⇅** ile yerini değiştireceğiniz iki kutuya sırayla dokunun. İşlemi tekrarlayabilir ve **✓** ile bitirebilirsiniz. Bu işlem elle sıralamaya geçer. Ayarlardan ekleme sırasına veya konu adına göre sıralamaya dönüp elle oluşturduğunuz sırayı daha sonra tekrar seçebilirsiniz.

Favoriler ve düzen ayarları telefondaki şifreli veritabanında her sunucu profili için ayrı tutulur. Sunucuya normal konu kayıtları gönderilir. Profil silinince o cihazdaki düzen de silinir. Çevrimdışı oluşturulan bir konu ilk eşitlemede sunucu kimliğini aldığında kutusu korunur.

Güncel sunucu konu listesinde Twemoji simgelerinin Unicode karşılığını gönderir. Web’deki simgeyi değiştirdiğinizde **Konular → Listeleri yenile** ile güncelleyin. Kutuda elle girdiğiniz emoji önceliklidir. Özel dosyalarda, diğer simge paketlerinde veya eski sunucuda baş harf kullanılabilir. Görünüm cihazın emoji desteğine bağlıdır.

### Rutinler ve açılış sayfası

Eski favoriler **Varsayılan** sayfasında korunur. **Ayarlar → Açılışta Bugün yerine Favorileri göster** seçeneği bu telefonda kalıcıdır. İlk bağlantı kurulana kadar Ayarlar açılır. Günlük liste için alttaki **Bugün**, rutinler için **★** düğmesini kullanın.

1. **★ → ☰ Varsayılan → Yeni rutin** ile boş bir sayfa açın ya da **Bu sayfayı kopyala** ile görünen kutulardan başlayın. Kopyadaki renk, boyut ve diziliş değişiklikleri asıl sayfayı etkilemez. Aynı konu hangi sayfada olursa olsun o günün tek kaydına gider.
2. **＋** ile konuları belirleyin. Rutin adının yanındaki oklarla sayfalar arasında gezebilir, adına dokunarak bütün rutinleri görebilirsiniz. Listedeki **✎** ile bir rutinin adını veya koşullarını değiştirin, gerekirse silin. Silmek konuları ve kayıtları etkilemez. Varsayılan silinemez.
3. İsterseniz **Rutini otomatik seç** seçeneğini açın. Başlangıçta kapalıdır. Koşulsuz rutinler yalnızca elle açılır. Otomatik modda okla veya listeden seçtiğiniz sayfa sabitlenir. Örneğin gece evde çalışıyorsanız Ofis sayfasını seçin. İşiniz bittiğinde **☰ → Otomatik seçime dön** düğmesini kullanın.
4. Saatler etkin sunucu profilinin saat dilimini izler. Cuma 22.00–02.00 aralığı cumartesi 01.59'u da kapsar. Mekân ve saat birlikte seçildiğinde ikisi de sağlanmalıdır. Önce mekânlı, ardından saatli, sonra belirli günlerle sınırlı kurallar öncelik alır. Eşitlikte listedeki ilk kural kazanır. **Eşitlikte öncelik için başa al** ile sıralamayı değiştirebilirsiniz. Eşleşme yoksa Varsayılan görünür.
5. Konum isteğe bağlıdır. Ayarlardaki ziyaret takibinde izlediğiniz koordinatlı **#place** konularını seçebilirsiniz. Bu takip kendi giriş ve çıkış kayıtlarını oluşturmaya devam eder. Rutinler yeni bir takip başlatmaz. **İzlenen mekânların dışında** yalnızca güncel ve yeterince kesin bir ölçümle seçilir. Ölçüm yoksa saat ve gün kuralları yine çalışır.

### Favori düzenini taşıma

1. Düzen değişikliklerini kaydedin. **Bugün → ★ → ⚙ → Dışa aktar** ile telefona JSON dosyası kaydedin. Dosyada sütun sayısı, yazı boyutu, sıralama, zemin, kutu boyutları, renkler, simge ayarları, kısa adlar, konu adları ve kategori yolları bulunur. **☰ → Tümünü dışa aktar** ile Varsayılan dahil tüm sayfaları tek dosyaya kaydedebilirsiniz. Dosya **şifresizdir**. Rutin adı, gün, saat ve varsa mekân adı ile kategori yolu da bulunur. Sunucu anahtarı, konu numaraları, koordinat alanları, notlar ve günlük kayıtlar dosyaya girmez. Dosya sınırı 4 MiB, profil başına rutin sınırı 100'dür.
2. İsterseniz **Not → Dosya gönder** ile dosyayı sunucuya gönderin. Diğer telefonda **Not → Paylaşımları göster veya yenile → Farklı kaydet** ile indirin. Sadece cihazda saklanan dosya da kullanılabilir.
3. Hedef profilde konuları yenileyin. **Bugün → ★ → ⚙ → Geri yükle** ile dosyayı seçin. İsim tekse kategori değişmiş olsa bile eşleşir ve değişen yol önizlemede gösterilir. Birden fazla aday varsa grup ve kategori yolu da aynı olmalıdır. Belirsiz veya bulunamayan konular ve tekrarlar atlanır. Konu oluşturulmaz.
4. Önizlemede eşleşen ve atlanan kutuları kontrol edin. Tek dosya varsayılan olarak **Yeni rutin olarak ekle** seçeneğiyle açılır. Eski dosyalar da kabul edilir. İsterseniz seçeneği kapatıp geçerli sayfaya birleştirin veya yalnızca aktarılan kutuları bırakın. Mevcut sayfaya aktarım onun otomatik seçim koşullarını değiştirmez.
5. Toplu aktarım eski sayfaların üzerine yazmaz. Aynı isim varsa yeni ada sıra numarası eklenir. Hiçbir kutusu eşleşmeyen dolu sayfalar atlanır. Bilerek boş bırakılmış sayfalar korunur. Mekân adı ve kategori yolu tek bir koordinatlı konuyla eşleştirilemezse rutin yalnızca elle seçilebilir. Hedef telefonda ziyaret takibini, otomatik seçimi ve açılış sayfasını ayrıca ayarlayın.

### ♫ Ses araçları

**Bugün → ♫** düğmesi yıldızın solundadır. Araçlar çevrimdışı çalışır. Her birinin sesini ayrı ayarlayabilir, dördünü birlikte kullanabilirsiniz. Ayarlar cihazda saklanır. Bu sayfa boşta geçen süre sayacını, alarm ayarlarını ve kayıtlarınızı değiştirmez.

- **Pomodoro** başlangıçta 25 dakika çalışma, 5 dakika kısa mola ve 4 tur sonunda 20 dakika uzun mola kullanır. **Ayarlar** ile süreleri, tur sayısını, otomatik geçişi ve evre sonu sesini seçin. Tik aralığını saniye cinsinden ayarlayın. **Rastgele tik ve sessizlik** açıkken sesli ve sessiz bölümlerin uzunluğu kendi üst sınırlarına göre ayrı ayrı seçilir. Örneğin 5 ve 4 ayarıyla 1–5 tik duyulur, ardından 1–4 tik atlanır.
- **Binaural ses** sol kanalda temel frekansı, sağda temel frekans ve farkın toplamını üretir. Varsayılan değerler 528 ve 533 Hz. Stereo kulaklık ve düşük sesle başlayın.
- **Gürültü üreteci** beyaz, pembe ve kahverengi seçenekleri sunar.
- **Metronom** için 30–300 BPM girin, artı ve eksi düğmelerini kullanın veya **Tempo tut** düğmesine adımlarınızla birlikte dokunun. Vurgu 0 iken vuruşlar eşittir. Örneğin 4 seçerseniz dört vuruşun ilki vurgulanır.

Ses açıkken veya sayaç çalışırken ayrı bir Android ön plan hizmeti kullanılır. Ekranı kapatabilirsiniz. Bildirim izni verirseniz bildirime dokunarak araçlara dönebilir veya **Tümünü durdur** ile durdurabilirsiniz. Kulaklık ayrıldığında ya da kalıcı ses odağı kaybında oynatma durur. Süreç sonlandırılırsa çalışma otomatik başlamaz. Bildirim ve pil ayarları telefon modeline göre değişebilir.

Saat sesleri [morethanpomodoro](https://github.com/turkerozturk/morethanpomodoro/tree/49af4d291968f1b1a7a71f41124e60164cd754fd) içindeki 15 WAV kaydı ve varsayılan tik sesidir. Kaynaklar, özgün adlar ve lisans bilgileri [credits.txt](app/src/main/assets/ticks/credits.txt) dosyasında ve **Saat kayıtları ve lisanslar** düğmesindedir.

### Ekran görüntüsü ve kalıcı filtreler

**Ayarlar → Güvenlik → Ekran görüntüsüne izin ver** seçeneği ilk kurulumda kapalıdır. Açınca bu cihazdaki bütün profillerde, web görünümünde ve DTT pencerelerinde ekran görüntüsü alabilirsiniz. Sunucu bilgilerini, notlarınızı ve özel verilerinizi paylaşmadan önce görüntüyü inceleyin. Deneme sonrasında korumayı tekrar açmak için izni kapatın.

**＋ Kayıt** veya **＋ Süre ekle → Filtreler** altında ilk kullanımda yalnızca konu adlarında arama seçilidir. Başlangıç, kategori ve **#food konularını göster** tercihleriyle birlikte seçiminiz sunucu profilinde saklanır. Gıdaları gizlemek genel kayıt seçicilerini ve tüm konuların kutu görünümünü etkiler. Bugün kaydedilmiş satırları ve Gıda sekmesini kullanmaya devam edebilirsiniz.

Kategori seçimine dokununca grup ve kategori adlarında arama yapabilirsiniz. Liste önce gruba, sonra kategoriye göre sıralanır.

**Favoriler → Etiketle konu seç** ile örneğin Banka kutusundan banka etiketli Para çekme konusunu açın. Süre, durum ve not işlemleri seçtiğiniz konuya uygulanır. Kutunun kendisi değişmez. Konunun kendi etiketlerine dokunarak aynı etiketi taşıyan diğer konulara da ulaşabilirsiniz.

**Favoriler → ▦** veya **Konular → Kategorilerde gezin** ile grup, kategori ve konu kutularını sırayla açın. Geri ile bir üst düzeye dönün. Uzun listelerde ilk harf şeridini yana kaydırabilirsiniz. Aynı harfe tekrar dokununca filtre kalkar. Arama alanına yazmak da harf filtresini kaldırır.

Etiket, gıda ve kategori kutucukları tam ekranda açılır. Klavye için **Ada göre ara** alanına dokunun. Yazmaya başlayınca harf şeridi gizlenir. **Tamam** klavyeyi kapatır ve sonuçları korur. **×** filtreyi temizler, **‹** önceki ekrana döner. Bugüne gıda eklerken sağ üstteki **＋ Yeni** ile aradığınız adı yeni gıda formuna taşıyabilirsiniz.

**Ayarlar → Seçim kutucukları** altında etiket, kategori ve gıda seçimlerinde kullanılan ortak sütun sayısı, yükseklik ve yazı boyutunu ayarlayın. Otomatik boyut Favorilerde açık sayfanın yazı boyutunu en az 20 sp olacak şekilde kullanır. Diğer sayfalarda 20 sp kullanılır.

**123 Değer gir** ile ilk satıra bir tutar yazın. Ondalık için virgül veya nokta kullanın, binlik ayırıcı kullanmayın. İlk satır yalnızca sayıysa değiştirebilir, üzerine ekleyebilir veya çıkarabilirsiniz. İlk satırda metin varsa sayı üstüne yeni satır olarak eklenir. Önizlemeyi kontrol edip kaydedin. Yeni kayıt tamamlanmış olarak açılır. Mevcut durum ve süre korunur, boşta geçen süre kullanılmaz. Normal kayıt formunda **Nota uygula** sonrasında formu da kaydedin.

### Gıdayı kutucuklarla seçme ve toplu giriş

**Gıda → Bugüne gıda ekle** ile bir kutuya dokunun, gramı veya öğün ifadesini (örneğin `a20+b5x2`) girip kaydedin. Aynı gıdaya tekrar miktar ekleyebilirsiniz. **Yeni gıda oluştur** ile adını ve isteğe bağlı miktarı girin. Gram alanını boş bırakırsanız yalnızca konu oluşturulur. Paket adındaki sayılar miktar olarak yorumlanmaz. **Yemek planı · yerel taslak** ayrı tutulur.

Sunucu ve telefonu güncelledikten sonra **Konular → Listeleri yenile** seçin. **Gıda → Toplu giriş · metin** her sunucu profili için normal plandan ayrı saklanır. Her satıra bir ad ve isteğe bağlı miktar yazın.

```text
çikolata 40
domates 120
ekmek
```

- Bir satıra dokunup düğmelerle gramı ayarlayın. **İncele ve kaydet** ile onayladığınızda eksik konular telefonda `#food` olarak oluşur. Boş veya sıfır gram tüketim kaydı oluşturmaz. Tekrarlanan miktarlar o günün kaydına eklenir. Yeni konuların sunucuya gönderilebilmesi için mobil konu düzenleme izni gerekir.
- **Gıda konusunu düzenle → konu → #food** ile 100 gramdaki besinleri ve varsayılan porsiyonu girin. Besin bilgileri girilene kadar yeni konu kalori toplamına sıfır katkı yapar. Varsayılan porsiyon web ile aynı `default 40` satırında tutulur. **Gıda seç** formunda hazır gelir. Hızlı listede ve ek gram alanında isterseniz düğmeyle kullanın. Öğün ifadesinde değiştirmek istediğiniz sayıya dokunun. Sihirbazda sayının yanındaki **±** düğmesini kullanın.
- **Etiketle konu seç** ile listede veya planda bir ürün seçebilirsiniz. Kaydedilmiş bir gıdanın **Bugünkü kaydı taşı** düğmesi günün tüm kaydını, notları ve ekleriyle taşır. Örneğin Çikolata konusundan çikolata etiketli bir ürüne geçin. Başka bir ürün için aynı etikete dokunun.
- Yalnızca gönderilmemiş gram eklemelerinden oluşan yeni kayıt çevrimdışı taşınabilir. Sunucudaki kaydı taşımak için bağlantı gerekir. Bekleyen başka değişiklikleri önce eşitleyin. Dolu hedefe taşıma yapılmaz.

### Gıda · çevrimdışı plan ve tüketim

Sunucuyu güncelledikten sonra telefonda **Konular → Listeleri yenile** seçin. İlk normal eşitleme de eski katalogda eksik olan besin verilerini alır. Bir gıdanın tanımını değiştirirseniz listeyi tekrar yenileyin. Sunucuda açıklamasının ilk satırında tek başına `#food` bulunan konular kullanılır. Web raporlarının kullandığı eski sıralı değerler ve etiketli biçim desteklenir. Besin değerleri 100 g içindir. Mobil kataloğa hesaplanmış değerler ve öğün etiketleri eklenir. Açıklamanın kalan metni gönderilmez.

**Gıda → Yemek planı · yerel taslak** altında **Gıda seç** ile aratarak miktar girebilir veya doğrudan satır satır yazabilirsiniz. Örnekteki konu adları kendi kataloğunuzda bulunmalıdır.

```text
yoğurt a40
yulaf ezmesi 2x30
yoğurt b50
elma 120,5 g
```

- Büyük harf gerekmez. Arama Türkçe karakterlerin sadeleştirilmiş karşılıklarını da tanır. Ondalık virgül veya nokta kullanabilirsiniz. Aynı adlı konularda **Düzelt** ile kategoriyi ve numarayı kontrol ederek doğru konuyu seçin. Numarayı biliyorsanız `#42 100` biçimini de kullanabilirsiniz.
- **Bugün** telefonda görülen bugünkü gıda kayıtlarını kapsar. Web’deki genel toplam gibi tüm durumlar dahildir. **Plan** yalnızca geçerli satırları, **Toplam** ise bugünkü kayıtlar ile planın toplamını gösterir. Eksik veya hatalı satırları tamamlayın. **Besinler ve öğünler** altında yağ, karbonhidrat, protein, lif, sodyum, doymuş yağ, şeker ve öğün toplamlarını inceleyin.
- Enerji konu verisindeki kcal alanından gelir. Makro yüzdelerinde payda, yağ × 9 + karbonhidrat × 4 + protein × 4 toplamıdır. Eksik besin alanları sıfır kabul edilir. Hatalı miktar satırları uyarıyla dışarıda tutulur. Web’in eski hatalı ifade yedeğinden dolayı bu satırlarda sonuçlar farklı olabilir.
- Her sunucu profili için bir yerel plan saklanır. Sekmeyi veya uygulamayı kapattığınızda plan kalır. Eşitlemek, planı sunucuya göndermez. Planı ertesi gün açarsanız kayıt hedefi, onayda gösterilen gün olur.
- Satırdaki **＋** yalnızca o satırı, **＋ Tümünü bugüne ekle** bütün planı kayda geçirir. Kaydedilen satırlar plandan çıkar. Diğer satırlar kalır. Yeni gıda kayıtları tamamlandı durumunda açılır. Var olan kayıtların durumu korunur. Bekleyen kayıtlar bağlantı sağlandığında normal eşitlemeyle gönderilir.
- Örnekteki yoğurt için günün tek kaydında `a40+b50` bulunur. Bu ifade iki öğünde 90 g eder. Bir kez daha 15 g girerseniz ilk satır `a40+b50+15` olur. Sonraki satırlardaki notlar korunur. İki cihazın ayrı ayrı yaptığı eklemeler toplanır. Aynı fiziksel tüketimi iki kez kaydetmeyin.
- Normal gıda kaydında **Öncekine eklenecek gram** alanını kullanın. Bir yanlışı düzeltmek için **Notun tamamını gör veya düzelt** ile ilk satırı düzenleyin. El ile düzenleme çakışmalarında **Bekleyenler** ekranını kontrol edin. Planlama ve gramaj kaydetme idle süresini etkilemez.

### ⏱ Aynı anda birden fazla konuyu takip etme

**Bugün** veya **Favoriler** ekranındaki **⏱ Kronometreler → ＋ Kronometre başlat** ile konu arayın. Favori kutusunun menüsünden veya Bugün listesindeki kayıt satırından da kronometre açabilirsiniz. Önceden bir entry oluşturmanız gerekmez. Telefonda yeni oluşturduğunuz konuyu önce sunucuyla eşitleyin.

- **Paralel** ile her konu kendi süresini kaydeder. Örneğin yürüyüş, çamaşır makinesi ve sesli kitap için üç kronometre başlatın. Aynı sırada **＋ Süre ekle** ile başka bir konuya süre yazabilirsiniz. Birini durdurmak diğerlerini ve Idle başlangıcını değiştirmez. Aynı konu için birden çok kronometre açılmaz.
- **Yalnızca göster** geçen süreyi gösterir. Kayıt süresini ve Idle’ı değiştirmez.
- **Süreyi kaydet, Idle duraklasın** standart web kronometresini kullanır. Bu modu telefondan başlatmak için ortak Idle açık olmalıdır. Sunucu açıkken başlatıp durdurun. Sunucu bu kronometrelere çalışırken de süre yazar.

Çubukta çalışan kronometrelerin sayısı, ilk başlayan konunun adı ve süresi görünür. Çubuğa dokunarak tümünü ayrı ayrı durdurabilirsiniz. **↥** yanındaki sayı eşitlenmeyi bekleyen işlem sayısıdır. **!** bağlantı bilgisini kontrol etmeniz gerektiğini gösterir.

**Cihaz değiştirme.** Telefonlarda aynı sunucu profilini seçin. **Kronometreleri otomatik eşitle** ilk olarak ortak Idle veya genel otomatik eşitleme açıksa açıktır. Bu seçimi profil bazında değiştirebilirsiniz. Açıkken başlangıç ve durdurma hemen gönderilir. Mobil uygulama ön planda yaklaşık 12 saniyede, görünür web sekmesi yaklaşık 10 saniyede bir listeyi kontrol eder. Telefonda **Kronometreleri eşitle** yalnızca kronometre işlemlerini gönderir ve güncel süreler için bugünün kayıtlarını alır. Normal **Eşitle** diğer değişiklikleri de gönderir. Otomatik kronometre eşitlemesini kapatırsanız bekleyen işlemleri bu düğmelerle gönderebilirsiniz.

**Çevrimdışı.** Paralel kronometre başlangıç ve bitiş saatlerini telefonda saklar. Ekran, uygulama veya telefon kapalıyken geçen süre de hesaba girer. Günler aşılırsa sunucu süreyi zamanlayıcı gün sınırına göre dağıtır. Paralel süre, durdurma sunucuya ulaştığında yazılır. Cihaz değiştirirken bekleyen işlemin kalmadığını kontrol edin. Kapalı bir cihaz diğer cihazın henüz gönderilmemiş işlemlerini göremez. İki cihaz aynı çalışmayı durdurursa ilk kabul edilen durdurma geçerli kalır. Aynı konunun kesişen çevrimdışı kayıtlarında kronometre ekranını kontrol edin. Yalnızca sunucunun reddettiği değişiklikler onayla silinebilir.

**Web.** Entry ekranında **Paralel kronometre** kutusunu işaretleyip kronometreyi başlatın. Tercih o konu için tarayıcıda saklanır. Webin geri sayım ve ses ayarları ayrı çalışır. Zaman kapsama raporu kesişen süreleri bir kez sayar. Konu sürelerinin toplamı bu nedenle kapsanan süreden büyük olabilir.

### ⇄ Boşta geçen süreyi otomatik eşitle

Önce sunucuyu ve telefonları güncelleyin. İki telefonda da aynı sunucu ve veritabanını seçin. Daha önce birbirinden bağımsız kullandığınız cihazlardaki bekleyen kayıtları **Eşitle** ile gönderin. Web’de **⇄** penceresinde sayaç kaydedilmiş bir aralığı içeriyorsa **Son kayıt bitişinden devam et** seçeneğini kontrol edin.

Her telefonda **Bugün** veya **Favoriler → ⇄ → Boşta geçen süreyi otomatik eşitle** seçeneğini bir kez açın. Ayar sunucu profiline özeldir ve başlangıçta kapalıdır. Bu izin, genel eşitlemeyi elle yaparken de gönderime hazır sürelerin otomatik gönderilmesini sağlar. HTTP kullanırken yalnızca güvendiğiniz ağda açın.

- **⇄✓** son kontrolde sunucuyla aynı başlangıcı gösterir. **⇄…** kontrol veya gönderim sürüyor demektir. **⇄!** görünürse düğmeye dokunarak nedeni ve son ölçümü inceleyin. Web’de **⇄** penceresinde telefonun sekiz karakterli kodu ve bildirdiği son süre görünür.
- **Süre ekle** ve tek konuya süre ekleme ekranları açılırken bağlantı kontrol edilir. Sunucu kaydı kabul ettiğinde başlangıç, kullanılan aralığın bitişine ilerler. Örneğin 30 dakikanın 20 dakikasını kaydederseniz tüm cihazlarda 10 dakika kalır. Kayıt sırasında geçen süre de saymaya devam eder. Eşitleme için ayrıca onay istenmez.
- Web yaklaşık 5 saniyede bir, Android ön planda yaklaşık 9 saniyede bir, aktarım penceresi açıkken 3,5 saniyede bir kontrol eder. Arka planda sürekli sorgulama yapılmaz. Uygulamaya dönünce ve normal eşitlemede yeniden kontrol edilir. Bağlantı kesilince telefon yerel süreyle çalışır. Bağlantı geri geldiğinde bekleyen süreler ön planda yaklaşık bir dakika içinde yeniden denenir.
- Otomatik süre gönderimi not, dosya veya yeni konu taslağı göndermez. Yeni konuya yazılan süre veya aynı kayıtta başka bir değişikliğin arkasında bekleyen süre için **Eşitle** kullanın. Çakışmaları **Bekleyenler** ekranında inceleyin. Genel otomatik eşitleme açıksa diğer değişiklikler her zamanki gibi gönderilir.
- Web’de boşta sayacını durduran bir zamanlayıcı çalışırken telefon yeni süre eklemeyi bekletir. Web’de sayacı sıfırlarsanız ortak sayacı kullanan telefonlar da yeni başlangıcı alır. Telefonda elle başlangıç girmeniz veya yerel sayacı sıfırlamanız bu telefonda otomatik eşitlemeyi kapatır.

### Elle aktarım

Otomatik eşitleme kapalıyken sayaçlar bağımsız çalışır. **⇄** ile elle aktarılan bilgi yalnızca başlangıç anıdır. Örneğin 8 dakika 40 saniye görünen sayaç, 5 saniye sonra karşı tarafta 8 dakika 45 saniyeyi gösterir. Elle aktarım kayıt oluşturmaz veya bekleyenleri göndermez.

- **Telefondan bilgisayara geçiş.** Telefonda **Bugün → ⇄ → Telefon → Web** yolunu izleyin. İki süreyi karşılaştırıp onaylayın. Web’de yeni süre göründüğünde devam edin. Bekleyen kayıtlar için ayrıca **Eşitle** düğmesini kullanın.
- **Bilgisayarı kapatmadan önce.** Telefonda **Bugün → ⇄** penceresini açık tutun. Web’de yüzen panelde **⇄** düğmesine basın. Telefondaki sekiz karakterli kodu ve süreyi karşılaştırıp doğru cihazı seçin. Web’de telefonun kaydettiği onaylanınca bilgisayarı kapatabilirsiniz. Aynı aktarımı telefondan **Web → Telefon** ile de başlatabilirsiniz.
- **Sık geçiş.** İsterseniz telefonda **Bugün ekranı açıkken web’den aktarım al** seçeneğini açın. Bu ayar sunucu profiline özeldir ve başlangıçta kapalıdır. Açıkken dar görünümde de aktarım alabilirsiniz. Telefonunuz beklerken metin, dosya veya konu adı gönderilmez. Ekran kilitliyken veya arkadayken bu özellik bağlantı kurmaz.
- **Bilgisayar zaten kapalıysa.** Telefon bir bağlantı veya eşitlemede gördüğü son web başlangıcını saklar. **Bugün → ⇄** penceresinde bağlantı kurulamazsa **Son sayacı al** seçeneğinde önce son kontrol zamanına ve başlangıç saatine bakın. Sunucudaki sonraki işlemler eksik olabilir. Saati biliyorsanız **Başlangıç gir** ile sunucunun saat diliminde örneğin 14:05 veya 14:05:30 yazın. Gerekirse **Dün** kutusunu işaretleyin. Bağlantı geri geldiğinde web’de **/reports/time/coverage** sayfasından aralıkları kontrol edin.

**En son nerede süre eklediğinizi hatırlamıyorsanız** önce kullandığınız cihazları eşitleyin. Web’de **⇄** penceresi sunucudaki son kayıtlı zaman aralığının bitişini gösterir. Telefonda ayrıca o telefondaki son süre kaydının bitişini görürsünüz. Sayaç kayıtlı aralığın gerisinde kaldığında **Son kayıt bitişinden devam et** seçeneği çıkar. İşlem yalnızca kullandığınız taraftaki sayacı değiştirir. Web’de sunucuda kayıtlı son bitiş, telefonda ise bilinen en geç bitiş esas alınır. Diğer cihazın eşitlenmemiş kayıtları henüz görünmez. Notlar, gramajlar ve başlangıç/bitiş saati bulunmayan toplam süre değişiklikleri bu bitişi belirlemez.

İki cihazın tarih ve saatini otomatik ayarlayın. Sunucu ile saat farkı 10 saniyeyi geçerse, sunucu profili uyuşmazsa veya web sayacı çalışan bir zamanlayıcı nedeniyle durmuşsa çevrimiçi aktarım yapılmaz. Aktarılacak aralık bilinen bir süre kaydıyla kesişiyorsa önce kayıtları kontrol edin. Cihazın daha yeni bir sayacı varsa eski onayın uygulanması engellenir. Web’de gönderilen istek 45 saniye geçerlidir. Onay ulaşmazsa tekrar denemeden önce telefonu kontrol edin.

### İki telefonla çalışma

Otomatik eşitleme açıksa cihaz değiştirirken **⇄✓** işaretini kontrol edin. Elle aktarım kullanıyorsanız ilk telefonda **Eşitle**, ardından **Telefon → Web** kullanın. İkinci telefonda **Eşitle**, ardından **Web → Telefon** seçin. Aynı süreyi yalnızca devam ettiğiniz cihazda kaydedin. Elle aktarımı her cihaz değişiminde tekrarlayın. Çevrimdışı kayıtlar sonraki eşitlemede kendi tarihlerine gider.

- Bir cihazın aynı işlemi yeniden göndermesi ikinci kez sayılmaz. İki bağımsız işlem farklıdır. Aynı konudaki bitişik veya ayrı zaman aralıkları toplanır. Aynı konu ve gün için kayıtlı bir aralıkla kesişen mobil süre eklemesi **Bekleyenler** ekranında onay bekler. **Telefonu uygula** kesişen süreyi de ekler. **Sunucuyu al** o gün o konu için bekleyen tüm yerel adımları ve henüz gönderilmemiş ekleri kaldırır.
- Ortak sayaçta farklı konulardaki kesişmeler de denetlenir. Elle aktarım modunda denetim aynı konuyla sınırlıdır. Zaman aralığı bulunmayan toplam süreler denetlenmez. Not, durum ve silme çakışmalarında iki sürümü kontrol edin. Her cihazın saati doğru olmalıdır.
- Süreyi tamamen bırakmak istediğinizde yüzen panelde **Geçmiş** düğmesinin solundaki **Sıfırla** ile web sayacını onaylayarak baştan başlatabilirsiniz. İşlem kayıtları ve eski geçmişi korur. Otomatik eşitlemesi kapalı telefonlar etkilenmez. Onay beklerken sayaç zaten değiştiyse eski işlem reddedilir.

### Metin ve dosya paylaşımı

1. Web'de ana sayfadaki **Not ve dosya paylaşımı** bağlantısını veya `/transfer` adresini açın. Telefonda **Not** sekmesini açın.
2. Web’den metin ya da dosya gönderin. Telefonda **Paylaşımları göster veya yenile** ile listeyi alın. **Metni oku** ile metni seçebilir veya yerel notun sonuna ekleyebilirsiniz. **Farklı kaydet** ile Android’in dosya seçicisinden hedef seçin. APK dosyaları otomatik kurulmaz.
3. Ters yönde **Notu gönder** taslağın tamamının kopyasını, **Dosya gönder** seçtiğiniz tek dosyayı gönderir. Web'de **Yenile** ile listeyi alın. Silme işlemi yalnızca sunucu kopyasını kaldırır. Gönderme ve indirme sırasında bağlantı gerekir. Hata halinde tekrar göndermeden önce listeyi yenileyin.

Android’in **Paylaş** menüsü için **Ayarlar → Dosya paylaşımı** seçeneğini açın. Daha önce WhatsApp paylaşımını açtıysanız ayar korunur. WhatsApp’ta medyasız dışa aktarın veya başka bir uygulamada **Paylaş → DTT Mobile** yolunu izleyin. Gönderen uygulamanın dosya okuma izni vermesi gerekir. Bir seferde en fazla 100 dosyadan istediklerinizi seçebilirsiniz.

- **Telefona kaydet** ile tek dosyanın adını ve hedefini, birden çok dosya için hedef klasörü seçin. Sunucu eşleştirmesi gerekmez.
- **DTT Web’e gönder** ile hedef sunucuyu kontrol edip onaylayın. Web’de `/transfer` listesini yenileyin. Medyasız TXT veya ZIP için **WhatsApp içe aktar** ile dosyayı indirmeden günlere ayırabilirsiniz.
- **WhatsApp sohbetini içe aktar** tek bir sohbeti telefonda önizler. Dosya paylaşım sınırını yükseltmek sohbet ayrıştırıcılarının sınırlarını değiştirmez.

Dosya başına varsayılan sınır 100 MiB. Telefonda **Cihaz sınırı**, web’de `/transfer` sayfasında **Sunucuya gönderilecek dosya başına sınır** üzerinden 1–1024 MiB seçebilirsiniz. Gönderirken küçük olan değer, telefona yerel kopya kaydederken cihaz ayarı uygulanır. Daha önce gönderilmiş dosyalar indirilebilir. Telefon her dosyayı sırayla ölçer. Gönderim sırasında uygulamanın özel önbelleğinde bir dosya kadar boş alan gerekebilir. Anonim geçici kopya aktarım bitince kapanır. Bir hata olursa tamamlanan öğeleri kontrol edin, yerel hedefte yarım kalan kopyayı silin.

**Notu gönder** metni UTF-8 olarak en fazla 64 KiB olabilir. Dosya şeklinde gönderilen büyük TXT, ZIP, uzantısız dosya veya diğer ikili içerikler dosya sınırına tabidir. Doğrudan paylaşılan düz metin DTT.txt olarak sunulur. Boş dosyalar kabul edilmez. Her dosya ayrı bir öğedir. Bu aktarım bir entry eki oluşturmaz. Paylaşımlar sunucuda ek klasörünün altındaki `mobile-transfer/<veritabanı kimliği>` klasöründe şifrelenmeden saklanır. Ek dizinini değiştirirseniz paylaşımları da taşıyın. Sunucuda oturum açmış kullanıcılar ve o veritabanının mobil anahtarına sahip cihazlar bu listeyi okuyabilir ve silebilir. Öğeleri işiniz bitince silin. İndirilen kopyalar Android uygulamasının özel alanının dışındadır.

**HTTP trafiği şifrelenmez.** API anahtarı, parola veya özel veri taşımayın. Paylaşımlar için güvenilir HTTPS kullanın. Bilinmeyen kaynaktan gelen APK’ları kurmayın.

### Health Connect

Özellik başlangıçta kapalıdır. Sağlık verileri için Android 14 veya üzerindeki yerleşik Health Connect kullanılır. Android 8’de günlük kayıt, paylaşım ve eşitleme çalışmaya devam eder.

1. Samsung Health kullanıyorsanız **Ayarlar → Health Connect → Uygulama izinleri → Samsung Health** üzerinden ilgili veriler için yazma izinlerini kontrol edin. Samsung Health’i açıp [eşitlemenin](https://developer.samsung.com/health/health-connect-faq.html) tamamlanmasını bekleyin. Health Connect’te bugün için hangi kayıtların bulunduğuna bakın.
2. DTT Mobile'da **Ayarlar → Health Connect → Bugünkü sağlık verilerini göster** seçeneğini açın. Adım, aktif enerji ve egzersiz için istediğiniz okuma izinlerini verin. Tüm mevcut kaynaklar hesaba katılır. [Telefonun kendi adımları](https://developer.android.com/health-and-fitness/health-connect/features/steps) Android 14 ve SDK uzantısı 20 veya üzerindeki destekli cihazlarda toplama dahil olabilir. Daha eski sistemlerde bir kaynak uygulama veri yazmalıdır.
3. **Bugün → Yenile** ekrandaki değerleri tekrar okur. Okuma, profilin saat diliminde gece yarısından o ana kadardır. Veri bulunmaması sıfır sayılmaz. Aktif enerji toplam kalori tüketimi değildir. Egzersiz dakikaları kaydedilen seanslardan gelir ve Samsung Health etkin süresiyle birebir aynı olmayabilir.
4. İsterseniz ayarlarda her ölçüm için o sunucuda ayrı bir konu seçin. DTT ön planda eşitleme başlattığında günün toplamını kayıt notuna yazar. Örneğin `376 steps`, `42.2 kcal` ve `18 min` biçimleri web ölçüm ayrıştırıcısına uygundur. İlk kayıt tamamlandı işaretlenir. Tekrar eşitleme önceki ölçümü günceller. Sayaçlara veya zaman aralıklarına süre eklemez. Mevcut başka notlar ve elle değiştirilen ölçümler korunur.
5. Eşlemeleri yalnızca veriyi toplayan telefonda açmanız önerilir. Her telefon ve sunucu kendi eşlemelerini tutar. **Eşleştirmeyi kaldır** yeni aktarımları durdurur. Önceden kuyruğa giren kayıtlar normal kayıtlar gibi arka planda gönderilebilir. Sağlık verisi arka planda okunmaz. Sistem izinlerini de kaldırmak için **İzinleri yönet** düğmesini kullanın.

## 4. Alarm, kayıt güvenliği ve sınırlar

- **Ayarlar → Alarm ayarları** ile süreyi seçin. Android 13 ve üzerinde bildirim iznini verin. Android 12 ve üzerinde kesin alarm erişimini isteğe bağlı açabilirsiniz.
- **Ses ve titreşim** telefonun bildirim kanalı ayarlarını açar. Bildirim sesi, sessiz mod ve Rahatsız Etmeyin ayarları geçerlidir. Hatırlatma bir bildirim sesi çalar ve belirlenen aralıkla yinelenir. Açık kalan bir siren veya TTS yoktur.
- **Turu sustur** bir sonraki süre eklemesine veya sayaç sıfırlamasına kadar sessize alır. Yalnızca seçili profil alarm üretir. Samsung'da gerekirse uygulamayı derin uyku listesinden çıkarın. Güç tasarrufu, Android'in uyku kotaları ve zorla durdurma hatırlatmayı veya arka plan işini geciktirebilir.
- Bugünün sınırı, sunucunun saat diliminde gece yarısıdır. Telefonun tarihi doğru olmalıdır. O ana kadar kaydedilmiş bütün işlemler özgün tarihleriyle korunur. Normal telefon sayacı gece yarısı yeniden başlar. Web’den alınan veya elle seçilen başlangıç gece yarısını aşabilir. Örneğin 23:55–00:10 aralığını bir konuya eklerseniz önceki güne 5, yeni güne 10 dakika yazılır. Mobil istemci günleri takvim tarihine göre ayırır. Web’de özel gün sınırı kullanıyorsanız kayıt tarihleri farklı olabilir. Aynı zaman aralığını iki cihazdan girerseniz toplamlar artar.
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
