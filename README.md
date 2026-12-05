<a id="languages"></a>

<p align="center">
  <img src="docs/logo.jpg" alt="RimpyDroid logo" width="200">
</p>

<h1 align="center">RimpyDroid</h1>

<p align="center">
  🇬🇧 <a href="#english">English</a> |  🇮🇶 <a href="#arabic">العربية</a>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Platform-Android%208.0%2B-green?style=flat-square" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/Version-1.0-blue?style=flat-square" alt="Version 1.0">
  <img src="https://img.shields.io/badge/Languages-16-orange?style=flat-square" alt="16 languages">
  <img src="https://img.shields.io/badge/License-MIT-lightgrey?style=flat-square" alt="MIT License">
</p>

<a id="english"></a>

# 🇬🇧 RimpyDroid: RimWorld mods on your phone

A free, open-source mod manager for **RimWorld on Android**, in the spirit of RimPy and RimSort. Download and update Steam Workshop mods, fix the load order and keep your collections, all from the phone. No Steam client, Steam account or PC needed.

**Works with:** Winlator, GameHub and **RimDroid**. RimpyDroid manages the files (the `Mods` folder and `ModsConfig.xml`); it does not run the game, so any launcher that reads those files will do. Pick the Mods and Config folders it uses in *Settings → Storage*.

## Install

1. Download the APK and open it on your phone (allow installs from this source if Android asks).
2. Open RimpyDroid and follow the welcome guide: it asks for file access and where your game files are.

## Quick start

1. **Get mods:** *Workshop* tab, search, or paste a Workshop or collection link, then tap **Download**. Mods already on your phone are found automatically.
2. **Choose and sort:** enable the mods you want, tap **Sort**, then open **Problems** and fix them in one tap.
3. **Play:** start RimWorld from your launcher.

## Main features

- **Workshop** search and browse, background downloads, one-tap updates (only changed parts are fetched). In the Steam browser, tap the **+** on the upper right corner of a mod's picture to put it on a download list without opening its page; the **Download** button at the bottom then downloads everything on the list (and the mod whose page is open).
- **Load order:** sort like RimPy / RimSort, drag to reorder, select several mods, undo and redo.
- **Problems:** missing dependencies, wrong order, incompatible or outdated mods, with one-tap fixes.
- **Collections:** keep a Workshop collection as one unit, or make your own. Each has its own folder with copies of its mods, so you can restore them or share them as a ZIP. Mods that are *not* from the Workshop (local ones) can be in a collection too: they are copied and known by their folder name.
- **Lists, save check, ZIP install, clean up, recycle bin, backups** of `ModsConfig.xml`.
- **16 languages**, including Arabic and Persian (right to left). Light, dark or system theme with your own accent colour.

## Tips

- On the **Mods** tab: the magnifier searches (the **.\*** button next to the field shows ready patterns: **^** starts with, **$** ends with, **^$** exact match, **|** any word, **.\*** your own regular expression. Pick one and type plain words, there is nothing to write), **Filter** picks a collection, and **Sort** chooses the order.
- To switch a mod, slide a mod row sideways: **Disable** (or **Enable**) appears, and the mod changes only when you tap it. Scrolling never switches a mod.
- **Make ZIP** (in the Mods menu) puts your mods in a ZIP in `RimpyDroid/Exports`, which you can share to another app. RimDroid cannot receive shared files, so the dialog has **Open RimDroid**: pick the ZIP in its mod installer. **Install from ZIP** takes several ZIP files at once.
- If Steam does not connect, try a VPN or another DNS.
- Mods without a `packageId` in `About.xml` cannot be put in the load order.
- Only public Workshop items can be downloaded.

## Privacy

No account and no personal data: the app signs in to Steam anonymously and only touches your Mods folder, `ModsConfig.xml`, and its own lists and collection folders. Mods are other people's code, so install ones you trust. Security issues: see [SECURITY.md](SECURITY.md).

## Credits and License

- Author: Mushussu Babylon. [MIT License](LICENSE).
- Sorting rules: [RimSort Community Rules Database](https://github.com/RimSort/Community-Rules-Database) (downloaded on demand). Steam access: [JavaSteam](https://github.com/Longi94/JavaSteam) (MIT).
- Workshop downloading follows `SteamAnonModDownloader` from [RimDroid](https://github.com/udarmolota/rimdroid) by udarmolota (MIT). See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- Not affiliated with Ludeon Studios, Valve, RimPy, RimSort or RimDroid. RimWorld is a trademark of Ludeon Studios.

---

<a id="arabic"></a>

<div dir="rtl">

# 🇮🇶 RimpyDroid: مودات RimWorld على هاتفك

مدير مودات مجاني ومفتوح المصدر للعبة **RimWorld على أندرويد**، على نهج RimPy وRimSort. نزّل مودات ورشة Steam وحدّثها، ورتّب ترتيب التحميل، واحتفظ بمجموعاتك، كل ذلك من الهاتف. لا تحتاج إلى برنامج Steam ولا إلى حساب Steam ولا إلى حاسوب.

**يعمل مع:** Winlator وGameHub و**RimDroid**. يتولى RimpyDroid إدارة الملفات (مجلد `Mods` وملف `ModsConfig.xml`) ولا يشغّل اللعبة، فأي مشغّل يقرأ هذه الملفات يصلح. اختر المجلدات التي يستخدمها للمودات وللإعدادات من *الإعدادات ← التخزين*.

## التثبيت

1. نزّل ملف APK وافتحه على هاتفك (اسمح بالتثبيت من هذا المصدر إن طلب أندرويد ذلك).
2. افتح RimpyDroid واتبع دليل البداية: يطلب صلاحية الملفات ومكان ملفات اللعبة.

## البدء السريع

1. **احصل على المودات:** تبويب *الورشة*، ابحث أو الصق رابط مود أو مجموعة، ثم اضغط **تنزيل**. المودات الموجودة على هاتفك تُكتشف تلقائياً.
2. **اختر ورتّب:** فعّل المودات التي تريدها، واضغط **ترتيب**، ثم افتح **المشاكل** وأصلحها بنقرة واحدة.
3. **العب:** شغّل RimWorld من المشغّل الذي تستخدمه.

## أهم المزايا

- **الورشة:** بحث وتصفح، تنزيل في الخلفية، تحديث بنقرة واحدة (تُجلب الأجزاء المتغيرة فقط). وفي متصفح Steam اضغط علامة **+** في الزاوية العليا اليمنى من صورة المود لإضافته إلى قائمة تنزيل دون فتح صفحته، ثم يُنزّل زر **تنزيل** في الأسفل كل ما في القائمة (والمود المفتوح صفحته).
- **ترتيب التحميل:** ترتيب مثل RimPy وRimSort، سحب لإعادة الترتيب، تحديد عدة مودات، تراجع وإعادة.
- **المشاكل:** اعتماديات ناقصة، ترتيب خاطئ، مودات متعارضة أو قديمة، مع إصلاح بنقرة واحدة.
- **المجموعات:** احتفظ بمجموعة من الورشة كوحدة واحدة أو أنشئ مجموعتك. لكل مجموعة مجلد خاص بنسخ من مودّاتها، فيمكنك استرجاعها أو مشاركتها بملف ZIP. والمودات **غير القادمة من الورشة** (المحلية) يمكن إضافتها إلى مجموعة أيضاً: تُنسخ وتُعرف باسم مجلدها.
- **القوائم، فحص ملف الحفظ، التثبيت من ZIP، التنظيف، سلة المحذوفات، نسخ احتياطية** لملف `ModsConfig.xml`.
- **16 لغة** منها العربية والفارسية (من اليمين إلى اليسار). مظهر فاتح أو داكن أو حسب النظام، مع لون مميز تختاره.

## نصائح

- في تبويب **المودات**: العدسة للبحث (والزر **.\*** بجانب الحقل يعرض أنماطاً جاهزة: **^** يبدأ بـ، **$** ينتهي بـ، **^$** تطابق تام، **|** أي كلمة، **.\*** تعبيرك النمطي الخاص. اختر نمطاً واحداً واكتب كلمات عادية، فلا شيء تكتبه من الرموز)، و**تصفية** لاختيار مجموعة، و**ترتيب** لاختيار طريقة الترتيب.
- لتفعيل مود أو تعطيله، اسحب صفّه جانبياً فيظهر زر **تعطيل** (أو **تفعيل**)، ولا يتغيّر المود إلا عندما تضغط عليه. والتمرير لا يغيّر أي مود أبداً.
- **إنشاء ZIP** (في قائمة المودات) يضع مودّاتك في ملف ZIP داخل `RimpyDroid/Exports` ويمكنك مشاركته مع تطبيق آخر. أما RimDroid فلا يستقبل الملفات المشاركة، لذلك في النافذة زر **فتح RimDroid**: اختر الملف من مثبّت المودات فيه. و**التثبيت من ZIP** يقبل عدة ملفات ZIP دفعة واحدة.
- إن لم يتصل التطبيق بـ Steam فجرّب VPN أو DNS آخر.
- المودات التي ليس لها `packageId` في `About.xml` لا يمكن وضعها في ترتيب التحميل.
- لا يمكن تنزيل إلا عناصر الورشة العامة.

## الخصوصية

لا حساب ولا بيانات شخصية: يسجّل التطبيق الدخول إلى Steam بشكل مجهول ولا يلمس إلا مجلد المودات وملف `ModsConfig.xml` وقوائمه ومجلدات مجموعاته. المودات شيفرة كتبها غيرك، فثبّت ما تثق به. للإبلاغ عن مشكلة أمنية انظر [SECURITY.md](SECURITY.md).

## الشكر والترخيص

- المؤلف: Mushussu Babylon. ترخيص [MIT](LICENSE).
- قواعد الترتيب: [RimSort Community Rules Database](https://github.com/RimSort/Community-Rules-Database) (تُنزَّل عند الطلب). الاتصال بـ Steam: [JavaSteam](https://github.com/Longi94/JavaSteam) (MIT).
- تنزيل مودات الورشة يتبع `SteamAnonModDownloader` من [RimDroid](https://github.com/udarmolota/rimdroid) للمطوّر udarmolota (MIT). انظر [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
- لا علاقة للتطبيق بـ Ludeon Studios أو Valve أو RimPy أو RimSort أو RimDroid. RimWorld علامة تجارية لشركة Ludeon Studios.

</div>
