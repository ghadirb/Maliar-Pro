# راهنمای تست مالیار پرو

این راهنما برای تست دستی آخرین بیلد Release شاخه توسعه مالیار پرو است. برای تست قابلیت‌های جدید، APK هم‌امضای مایکت را نصب کنید و داده‌های موجود را حذف نکنید. چون بیلد محلی پروژه به JDK 17 نیاز دارد، پیشنهاد می‌شود APK را با GitHub Actions بسازید و روی یک گوشی یا شبیه‌ساز آزمایشی نصب کنید.

## آماده‌سازی

1. از اطلاعات برنامه در نسخه‌ی آزمایشی پشتیبان بگیرید.
2. APK ساخته‌شده از آخرین commit برنچ را نصب کنید.
3. برای تست تمیز، برنامه را روی دستگاه آزمایشی نصب کنید یا داده‌های برنامه را پاک کنید.
4. مجوز اعلان را در صورت درخواست تأیید کنید.
5. چند درآمد، هزینه، هدف، بدهی، قسط و یادآوری نمونه ثبت کنید.
6. برای تست تاریخ، ساعت و منطقه‌ی زمانی دستگاه را بررسی کنید.

## داده‌ی نمونه پیشنهادی

- درآمد: ۲۰٬۰۰۰٬۰۰۰ تومان
- هزینه خوراک: ۳٬۰۰۰٬۰۰۰ تومان
- هزینه حمل‌ونقل: ۱٬۰۰۰٬۰۰۰ تومان
- یک بدهی پرداخت‌نشده با سررسید آینده
- یک هدف مالی با مبلغ هدف و تاریخ آینده
- یک قسط فعال
- یادآوری یک‌باره و یک یادآوری تکرارشونده

## چک‌لیست قابلیت‌ها

### حسابداری و داشبورد

- یک درآمد و هزینه ثبت کنید؛ تراز و جمع‌ها را بررسی کنید.
- در کارت «امروز من» هزینه امروز، هزینه ۷ روز اخیر و پس‌انداز دوره را بررسی کنید.
- چند هزینه در دسته‌های مختلف ثبت کنید و بیشترین دسته هزینه را بررسی کنید.
- یک هزینه با تاریخ روز قبل ثبت کنید و مطمئن شوید در «هزینه امروز» نمایش داده نمی‌شود.
- برنامه را ببندید و دوباره باز کنید؛ اطلاعات نباید از بین برود.
- در فهرست درآمد و هزینه روی «فیلتر ماه/سال» بزنید، یک سال و ماه شمسی معتبر وارد کنید و فقط همان ماه را ببینید.
- «پاک کردن فیلتر» را بزنید و بازگشت همه‌ی تراکنش‌ها را بررسی کنید؛ فیلتر نباید داده‌ای را حذف کند.

### بودجه و مبلغ قابل‌خرج

- حداقل چند هفته هزینه ثبت کنید و از دستیار بپرسید: «بودجه هفتگی چقدر باشد؟»
- بپرسید: «برای بودجه دسته‌ای پیشنهاد بده».
- نزدیک شدن به سقف بودجه و عبور از آن را بررسی کنید.
- بپرسید: «چقدر می‌توانم خرج کنم؟» و مطمئن شوید پاسخ با برچسب «پیشنهادی/تخمینی» نمایش داده می‌شود.
- در نبود سابقه‌ی کافی، باید پیام کمبود داده نمایش داده شود، نه عدد ساختگی.

### تحلیل، پیش‌بینی و صرفه‌جویی

- بپرسید: «امروز چقدر خرج کردم؟» و «این ماه چقدر خرج کردم؟».
- بپرسید: «بیشترین هزینه‌ام کدام است؟».
- بپرسید: «چه روزهایی بیشتر خرج می‌کنم؟».
- بپرسید: «چطور صرفه‌جویی کنم؟».
- بپرسید: «پیش‌بینی ۱۵ روزه چیست؟» و تخمینی بودن پاسخ را بررسی کنید.
- بپرسید: «چرا این ماه بیشتر از ماه قبل خرج کردم؟»؛ باید بازه‌ی هم‌طول از ابتدای دوره مالی قبلی با بازه جاری مقایسه شود و دسته‌ای که بیشترین افزایش هزینه را داشته مشخص شود.
- شروع دوره مالی را روی روزی غیر از اول ماه تنظیم کنید و مقایسه دوره جاری/قبلی را دوباره بررسی کنید.
- سؤال «هزینه‌های برج ۱۱ چقدر بوده؟» را با چند هزینه در ماه ۱۱ آزمایش کنید؛ باید گزارش بدهد و هرگز پنجره ثبت هزینه باز نشود.
- برای تست هشدار ناهنجاری، دو هزینه کوچک و یک هزینه بیش از دو برابر میانگین ثبت کنید.

### اهداف و پس‌انداز

- یک هدف با مبلغ هدف، پیشرفت فعلی و تاریخ آینده بسازید.
- بپرسید: «برای هدفم ماهانه چقدر پس‌انداز کنم؟».
- بپرسید: «با پس‌انداز فعلی چه مدت تا رسیدن به هدف مانده؟».
- هدف تکمیل‌شده یا هدف بدون تاریخ معتبر را تست کنید؛ پاسخ باید شفاف باشد.
- وضعیت صندوق اضطراری و درصد پیشرفت را بررسی کنید.

### بدهی و اقساط

- بپرسید: «مجموع بدهی‌ها چقدر است؟».
- نزدیک‌ترین سررسید و تعداد اقساط فعال را بررسی کنید.
- برای بدهی دارای مبلغ قسط بپرسید: «اگر ماهانه یک میلیون بیشتر بپردازم چه می‌شود؟».
- مطمئن شوید سناریو فقط گزارش می‌دهد و هیچ پرداختی ثبت نمی‌کند.

### تصمیم‌یار خرید و سناریو

- بپرسید: «می‌خواهم گوشی ۳۰ میلیون تومانی بخرم».
- بپرسید: «اگر ۱۰ میلیون تومان خرج کنم چه می‌شود؟».
- موجودی قبل و بعد، هشدار منفی شدن و تخمینی بودن نتیجه را بررسی کنید.
- بعد از این پرسش‌ها، فهرست هزینه‌ها را بررسی کنید؛ نباید رکورد جدیدی ساخته شده باشد.

### دستیار و ثبت سریع

- یک پیام ساده مانند «۵۰۰ هزار تومان برای خرید هزینه کردم» ارسال کنید.
- پیش‌نمایش را بررسی کنید و بدون تأیید خارج شوید؛ نباید تراکنشی ثبت شود.
- دوباره همان پیام را تأیید کنید؛ فقط یک تراکنش باید ساخته شود.
- پیام مبهم یا بدون مبلغ را تست کنید؛ دستیار باید درخواست توضیح کند.
- پرسش‌های مالی ساده را در حالت بدون اینترنت تست کنید؛ پاسخ‌های محلی باید همچنان کار کنند.

### منبع پاسخ و عیب‌یابی مسیر دستیار

- یک پرسش مالی را که با محاسبه قطعی برنامه پاسخ داده می‌شود بپرسید؛ زیر پاسخ باید برچسب «پاسخ بر اساس داده‌ها و محاسبات خود برنامه» دیده شود.
- یک پرسش عمومی بپرسید که به مدل آنلاین می‌رود؛ برچسب «پاسخ مدل هوش مصنوعی آنلاین» باید نمایش داده شود.
- در صورت قطع اینترنت یا نامعتبر بودن کلید، پاسخ جایگزین باید با برچسب «پاسخ جایگزین؛ مدل آنلاین پاسخ نداد» مشخص شود.
- پیام‌های تأیید/لغو و پیام‌های سیستمی نباید به‌اشتباه پاسخ آنلاین معرفی شوند.
- عبارت «گزارش مسیر دستیار» را ارسال کنید؛ شمارنده‌های محلی مسیرها باید نمایش داده شوند.
- چند بار این گزارش را بگیرید؛ هیچ متن سؤال/پاسخ، نام اشخاص، مبلغ یا جزئیات مالی نباید در گزارش ظاهر شود.
- آمار مسیریابی فقط در حافظه محلی دستگاه ذخیره می‌شود و هیچ داده‌ای به سرور ارسال نمی‌کند.

### حذف امن سوابق مالی از دستیار

- «آخرین هزینه را حذف کن» باید ابتدا نوع، عنوان و مبلغ دقیق رکورد را در پیش‌نمایش نشان دهد؛ قبل از ارسال «تأیید» هیچ رکوردی حذف نشود.
- «لغو» باید عملیات را بدون تغییر داده لغو کند.
- پس از نمایش پیش‌نمایش، اگر رکورد تغییر یا حذف شده باشد، تأیید نباید رکورد دیگری را حذف کند.
- «هزینه ناهار را حذف کن» فقط وقتی مجاز است که دقیقاً یک رکورد با عنوان منطبق پیدا شود.
- اگر چند رکورد منطبق باشند، دستیار باید گزینه‌ها را نشان دهد و درخواست عنوان دقیق‌تر کند؛ نباید اولین مورد را حدس بزند.
- حذف درآمدی که مرجوعی فروش دارد باید مسدود شود تا سابقه مرجوعی از بین نرود.
- حذف دارایی متصل به درآمد، هزینه، بدهی، قسط یا پرداخت دوره‌ای باید مسدود شود تا ارجاع حساب‌ها خراب نشود.
- حذف بدهی تسویه‌شده باید مسدود شود تا سابقه تسویه و هزینه متناظر باقی بماند.
- حذف بدهی پرداخت‌نشده و هدف مالی فقط پس از پیش‌نمایش و تأیید صریح انجام شود.
- پس از حذف هزینه یا درآمد، موجودی حساب و موجودی کالا (برای فروش) باید مطابق منطق AccountingManager به‌روز شود.
- پرسش یا تحلیل دارای واژه «حذف» نباید بدون عبارت عملیاتی صریح وارد مسیر حذف شود.

### ویرایش امن درآمد و هزینه از دستیار

- «مبلغ هزینه ناهار را به ۵۰۰ هزار تومان تغییر بده» باید فقط همان هزینه یکتا را پیدا کند و پیش‌نمایش مبلغ قبلی/جدید نشان دهد.
- پیش از «تأیید»، مبلغ، حساب، دسته‌بندی، تاریخ و توضیحات نباید تغییر کنند.
- با «لغو» هیچ تغییری انجام نشود.
- پس از تأیید، فقط مبلغ تغییر کند؛ موجودی حساب باید با مبلغ جدید هماهنگ شود.
- برای درآمد عادی نیز تغییر مبلغ را تست کنید؛ موجودی حساب باید به‌اندازه اختلاف مبلغ اصلاح شود.
- برای فروش کالا، تغییر مبلغ باید موجودی انبار و بهای تمام‌شده را با منطق موجود برنامه سازگار نگه دارد.
- فروش دارای مرجوعی باید از ویرایش مبلغ مسدود شود.
- درآمد متصل به فروش اعتباری مشتری باید از این مسیر مسدود شود تا مانده‌حساب مشتری ناسازگار نشود.
- اگر چند هزینه/درآمد عنوان مشابه دارند، دستیار باید چند مورد را نمایش دهد و انتخاب دقیق‌تر بخواهد؛ نباید اولین مورد را تغییر دهد.
- اگر رکورد بعد از پیش‌نمایش تغییر کرده یا حذف شده باشد، تأیید باید لغو شود.
- پرسش تحلیلی مانند «هزینه‌های این ماه را تحلیل کن» نباید وارد مسیر ویرایش شود.
- مبلغ صفر یا منفی و مبلغی که قابل تشخیص نیست باید رد شود.

### یادآوری

- یادآوری یک‌باره برای چند دقیقه‌ی آینده بسازید و اعلان را بررسی کنید.
- یادآوری روزانه و هفتگی بسازید.
- چند روز هفته را انتخاب کنید و اجرای روز انتخاب‌شده را بررسی کنید.
- عبارت‌های «روزهای کاری» و «شنبه تا چهارشنبه» را از طریق دستیار تست کنید.
- یادآوری را ویرایش، خاموش و حذف کنید.
- سکوت شبانه و اولویت زیاد را جداگانه بررسی کنید.

### تقویم و ویجت

- درآمد، هزینه، قسط، بدهی و یادآوری را در تاریخ‌های مختلف ثبت کنید.
- در تقویم شمسی هر روز را انتخاب کنید و رویدادهای همان روز را بررسی کنید.
- ویجت را به صفحه اصلی اضافه کنید.
- مقدار موجودی و نزدیک‌ترین یادآوری را بررسی کنید.
- روی ویجت بزنید؛ باید برنامه باز شود.
- پس از ثبت یا حذف تراکنش، به‌روزرسانی ویجت را بررسی کنید.

## تست امنیت و انتشار

- APK را با ابزارهای Play Console یا اسکنر امنیتی بازار/مایکت بررسی کنید.
- مجوزهای برنامه را با فهرست مورد انتظار مقایسه کنید؛ مجوز اضافی نباید اضافه شده باشد.
- در حالت بدون اینترنت، ثبت و نمایش داده‌های محلی را بررسی کنید.
- کلید API یا توکن خرید را در لاگ، APK یا فایل‌های قابل مشاهده جست‌وجو نکنید.
- خرید اشتراک را فقط در محیط واقعی همان فروشگاه و با حساب آزمایشی بررسی کنید.
- بازیابی پشتیبان را روی دستگاه دوم، پس از تهیه‌ی نسخه پشتیبان، تست کنید.

## موارد خارج از این نسخه

استخراج کامل اطلاعات تراکنش از صوت و اسکن رسید هنوز پیاده‌سازی نشده‌اند و تست عملکردی آن‌ها در این نسخه انجام نمی‌شود.

## ثبت نتیجه

برای هر مورد نتیجه‌ی «موفق»، «ناموفق» یا «نیازمند بررسی» و همچنین مدل دستگاه، نسخه اندروید، شماره بیلد و زمان تست را ثبت کنید. در صورت خطا، مراحل بازتولید، متن ورودی و تصویر صفحه را همراه گزارش ارسال کنید.


### ویرایش امن مشخصات مشتری از دستیار — نسخه 2.5.1

- «نام مشتری احمدی را به محمدی تغییر بده» باید فقط در صورت تطبیق دقیق و یکتای مشتری، پیش‌نمایش نام فعلی و جدید را نشان دهد.
- «شماره تماس مشتری احمدی را به 0912xxxxxxx تغییر بده» باید شماره را اعتبارسنجی کند؛ شماره کمتر از ۷ رقم رد شود.
- «توضیحات مشتری احمدی را به مشتری خوش‌حساب تغییر بده» باید فقط توضیحات همان مشتری را تغییر دهد.
- پیش از تأیید، هیچ فیلدی تغییر نکند؛ با «لغو» هیچ تغییری انجام نشود.
- نام مشتری مبهم یا تکراری باید رد شود و درخواست نام دقیق‌تر کند؛ نباید اولین مشتری انتخاب شود.
- پس از تأیید، فهرست فروش‌ها، پرداخت‌ها، بدهی، گردش حساب و مانده مشتری را قبل و بعد مقایسه کنید؛ همه باید بدون تغییر بمانند.
- اگر مشخصات مشتری بین پیش‌نمایش و تأیید از صفحه دیگری تغییر کند، عملیات دستیار باید متوقف شود.
- پس از تغییر نام، جست‌وجو و نمایش سابقه مشتری با نام جدید را بررسی کنید؛ شناسه و سوابق قبلی باید حفظ شوند.
- ویرایش شماره تماس و توضیحات نباید هیچ رکورد مالی جدیدی ایجاد کند.


### ویرایش امن مشخصات کالا از دستیار — نسخه 2.5.2

- «دسته‌بندی کالای لپ‌تاپ را به دیجیتال تغییر بده» باید فقط در صورت یافتن یک کالای یکتا، پیش‌نمایش دسته‌بندی قبلی و جدید را نشان دهد.
- «برند کالای گوشی سامسونگ را به سامسونگ تغییر بده»، «مدل کالا ...» و «بارکد کالا ...» را جداگانه تست کنید.
- قبل از ارسال «تأیید»، هیچ مشخصه‌ای تغییر نکند؛ «لغو» باید بدون نوشتن در دیتابیس پایان یابد.
- اگر چند کالا با عبارت واردشده تطبیق دارند یا هیچ کالایی پیدا نمی‌شود، دستیار باید نام دقیق‌تر بخواهد و هیچ موردی را حدس نزند.
- پس از تأیید، دسته‌بندی/برند/مدل/بارکد را بررسی کنید؛ نام اصلی کالا باید ثابت بماند.
- تعداد موجودی، حداقل موجودی، میانگین بهای خرید، قیمت‌های بازار، قیمت‌های دستی، تاریخچه خرید و سوابق فروش را قبل و بعد مقایسه کنید؛ نباید تغییر کنند.
- اگر مشخصات کالا پس از پیش‌نمایش از صفحه دیگری تغییر کند یا کالا حذف شود، تأیید دستیار باید عملیات را متوقف کند.
- ویرایش مشخصات کالا نباید تراکنش خرید/فروش یا اصلاح موجودی جدیدی بسازد.
- تلاش برای تغییر نام کالا یا قیمت خرید/فروش را از این مسیر انجام ندهید؛ این نسخه عمداً فقط فراداده‌های دسته‌بندی، برند، مدل و بارکد را ویرایش می‌کند.


## Assistant inventory adjustment (2.5.3)
- Ask: «موجودی کالای [نام دقیق] را ۳ عدد افزایش بده» and verify the assistant shows current, delta, and resulting quantity without writing.
- Confirm and verify stock changes once and one inventory-adjustment history row is added.
- Repeat with «۲ عدد کاهش بده»; verify a negative resulting quantity is rejected.
- Cancel a preview and verify both stock and adjustment history remain unchanged.
- Change stock through a purchase/sale between preview and confirmation; verify confirmation aborts without overwriting the newer stock.
- Verify minimum-stock threshold, average unit cost, purchases, and sales remain unchanged.
- Ask a question such as «موجودی کالا چقدر است؟» and verify it is not treated as a write command.


## Inventory adjustment calculator unit tests (2.5.4)
- Verify adding a positive delta returns the expected stock.
- Verify reducing stock to exactly zero is allowed.
- Verify negative resulting stock is rejected.
- Verify zero, negative-zero, NaN, and infinite deltas are rejected.
- Verify negative or non-finite starting stock is rejected.
- Verify the assistant's inventory preview renders each field on its own line.


## Assistant manual market-price entry (2.5.5)
- «قیمت عمده کالای لپ‌تاپ را ۲۵ میلیون تومان ثبت کن» must show product, wholesale type, and amount in a preview; it must not write before confirmation.
- «قیمت خرده کالای گوشی را ۱۵ میلیون تومان ثبت کن» must create a RETAIL quote only after confirmation.
- Cancel either preview and verify no quote was added.
- Confirm and verify exactly one new manual quote is appended; prior quotes and their timestamps remain unchanged.
- Verify product name ambiguity or no match is rejected without writing.
- Verify missing price type or invalid/zero amount is rejected without writing.
- Change or delete the product after preview; confirmation must abort rather than attach the quote to a different product.
- Verify existing purchase history, stock, average cost, and historical sales prices remain unchanged.
- Ask «قیمت لپ‌تاپ چقدر است؟» and verify it is handled as a question, not a write command.


### پرسش روند قیمت از دستیار — نسخه 2.5.6
- «قیمت عمده کالای لپ‌تاپ نسبت به دفعه قبل چقدر تغییر کرده؟» را بپرسید؛ باید دو ثبت عمده جدید را مقایسه کند.
- پرسش روند خرده باید فقط قیمت‌های خرده را مقایسه کند و برعکس.
- با کمتر از دو قیمت معتبر، پیام کمبود سابقه نمایش داده شود و درصد حدسی ساخته نشود.
- نام کالای ناموجود یا مبهم نباید به کالای دیگری نسبت داده شود.
- پرسش روند قیمت باید پاسخ محلی بدهد و به ثبت قیمت، هزینه، خرید یا فروش تبدیل نشود.
- تاریخ، منبع هر دو ثبت، مبلغ قبلی/فعلی، اختلاف و درصد تغییر را بررسی کنید.
- پس از پرسش، تعداد و محتوای قیمت‌ها، موجودی، خریدها و فروش‌ها باید بدون تغییر بماند.

## نسخه 2.5.6 — تحلیل روند تاریخچه قیمت بازار
- روند قیمت خرده و عمده مستقل محاسبه می‌شود.
- فقط قیمت‌های مثبت و متناهی با نوع قیمت یکسان وارد مقایسه می‌شوند.
- حداقل دو ثبت معتبر لازم است؛ در غیر این صورت سابقه کافی اعلام می‌شود.
- درصد تغییر نسبت به قیمت قبلی محاسبه می‌شود؛ قیمت صفر، منفی، NaN و بی‌نهایت نادیده گرفته می‌شوند.
- مرتب‌سازی بر اساس زمان ثبت نزولی و در زمان برابر بر اساس شناسه نزولی است.
- قابلیت فقط خواندنی است و نباید هیچ قیمت، خرید، فروش، موجودی یا ردیف مالی را تغییر دهد.


### هشدار جهش غیرعادی قیمت بازار — نسخه 2.5.7
- برای کالایی شش قیمت خرده ثبت کنید؛ پنج ثبت نخست مبنای مقایسه و ثبت ششم قیمت جدید باشد.
- افزایش بیش از ۲۰٪ نسبت به میانه پنج ثبت قبلی باید هشدار بدهد.
- کاهش بیش از ۲۰٪ نیز باید هشدار بدهد؛ تغییر کمتر از آستانه نباید هشدار شود.
- با کمتر از پنج سابقه قبلی، هیچ جهش غیرعادی قطعی اعلام نشود.
- قیمت‌های عمده و خرده جداگانه بررسی شوند و داده نامعتبر در محاسبه وارد نشود.
- هشدار فقط پیشنهاد بررسی منبع است و قیمت، خرید، فروش و موجودی را تغییر نمی‌دهد.


## نسخه 2.5.8 — مقایسه دوره‌ای بازار و حاشیه سود تخمینی
- قیمت خرده و عمده مستقل بمانند.
- مقایسه هفتگی/ماهانه از آخرین ثبت هر یک از دو بازه مجاور انجام شود؛ نبود ثبت در هر بازه باید «سابقه کافی نیست» نشان دهد.
- داده منفی، صفر، NaN و بی‌نهایت در مقایسه وارد نشود.
- میانگین بهای خرید با وزن تعداد خریدها محاسبه شود.
- حاشیه سود ناخالص فقط تخمینی و بر اساس آخرین قیمت خرده بازار باشد؛ هزینه‌های جانبی و قیمت فروش واقعی لحاظ نمی‌شوند.
- اگر قیمت بازار پایین‌تر از بهای خرید است، هشدار فاصله منفی نمایش داده شود.
- همه تحلیل‌ها فقط خواندنی باشند و هیچ خرید، فروش، موجودی یا سابقه مالی را تغییر ندهند.

- رتبه‌بندی کالاها باید پنج مورد با بیشترین افزایش و پنج مورد با بیشترین کاهش را از آخرین دو ثبت معتبر هر نوع قیمت نمایش دهد.
- تغییرات خرده و عمده در رتبه‌بندی با برچسب جدا نمایش داده شوند؛ کالاهای بدون دو ثبت معتبر وارد رتبه‌بندی نشوند.
- رتبه‌بندی فقط خواندنی باشد و هیچ سابقه یا قیمت جدیدی ثبت نکند.


### ثبت دقیق قیمت بازار و بهای خرید — نسخه 2.5.9
- در صفحه هر کالا، قیمت دستی را یک بار با نوع «خرده» و بار دیگر با نوع «عمده» ثبت کنید؛ نوع هر رکورد باید درست ذخیره و در تاریخچه جداگانه نمایش داده شود.
- ثبت قیمت با مقدار خالی، صفر، منفی یا عدد نامعتبر باید رد شود و هیچ رکوردی ایجاد نکند.
- دو خرید با تعداد متفاوت ثبت کنید؛ میانگین بهای خرید باید بر اساس تعداد (میانگین موزون) محاسبه شود، نه میانگین ساده قیمت‌ها.
- در ثبت خرید، تعداد خالی به‌صورت پیش‌فرض ۱ در نظر گرفته شود؛ تعداد صفر، منفی یا غیرعددی باید رد شود و نباید خرید ثبت کند.
- پس از هر ورودی نامعتبر، تعداد خریدها، قیمت‌های بازار و موجودی را بررسی کنید؛ نباید تغییری کرده باشند.
- لغو ثبت قیمت یا خرید باید بدون نوشتن اطلاعات پایان یابد.


## Assistant provider context parity (2.5.10)
- Configure a Liara personal key and ask a question that names one existing customer. Verify the answer uses that customer's actual balance and matching ledger movements, not another customer's data.
- Ask a question naming a product and verify the response uses matching inventory details when available.
- Repeat the same customer/product questions through the shared proxy and GapGPT paths; the retrieved local context should be equivalent across providers.
- Ask a broad question with no matching name and verify the assistant does not invent a specific record or claim that the model can query the live database.
- Verify long analytical answers are not prematurely cut off by the Liara response token limit.
- Confirm analysis questions never trigger a write preview; all supported write operations still require the app's explicit confirmation flow.

 
## جست‌وجوی سراسری — نسخه 2.5.11
- از میانبر «جست‌وجوی سراسری در اطلاعات» در خانه وارد شوید.
- نام کامل و بخشی از نام مشتری را جست‌وجو کنید؛ نام و شماره تماس/توضیحات همان مشتری باید در نتایج دیده شود.
- نام یا بخشی از نام کالا را جست‌وجو کنید؛ موجودی و میانگین بهای خرید همان کالا نمایش داده شود.
- شرح و دسته‌بندی درآمد و هزینه را جست‌وجو کنید؛ نتایج هر دو نوع تراکنش با برچسب جدا نمایش داده شوند.
- نام تأمین‌کننده یا شرح تراکنش کسب‌وکار را جست‌وجو کنید.
- شکل‌های عربی «ي/ك» و فارسی «ی/ک» باید در جست‌وجو معادل در نظر گرفته شوند.
- جست‌وجو فقط خواندنی است؛ تعداد رکوردهای مالی، مانده حساب‌ها، موجودی کالا و سوابق مشتری پس از جست‌وجو نباید تغییر کند.
- با عبارت بدون نتیجه، پیام «موردی پیدا نشد» نمایش داده شود و برنامه متوقف نشود.
- مسیر ارائه‌دهنده اصلی دستیار و کلید GapGPT را قبل و بعد از این نسخه بررسی کنید؛ باید بدون تغییر و همچنان انتخاب اصلی باقی بماند.


## Customer invoices and loyalty (2.5.12)

- Upgrade a database created on schema 30 and confirm migration to 31 preserves customers, ledger entries, incomes, returns, and account balances.
- Register a customer-linked credit product sale of 250,000 toman: exactly 2 loyalty points are earned in the same transaction as the income and receivable entry.
- Return 100,000 toman of that sale: one point is reversed; return another 100,000 toman: the remaining point is reversed. After only 150,000 toman returned, the remaining net sale is still 100,000 toman and one point remains. Repeating the same return request must not duplicate reversals.
- A sale created before the loyalty feature must not create a negative loyalty entry when it is returned.
- Redeem points with an explicit manager confirmation; reject blank reward descriptions, zero/negative points, and redemption above the available balance. Confirm every redemption appears in the immutable history.
- Create a pro-forma PDF and verify it does not create an income, receivable, stock movement, or account balance change.
- Export a PDF invoice from a customer-linked sale and verify the customer, date, sale number, item, quantity, discount, and final amount.
- Confirm Persian text is rendered right-to-left and the PDF can be saved using Android's document picker.
- Confirm GapGPT remains the primary assistant provider and its endpoint/key configuration is unchanged; Liara settings remain independent.


## Customer cash sales and loyalty (2.5.13)
- Record a cash sale for an existing customer and verify it creates one income, reduces stock when a product is selected, increases the selected cash/bank account, and earns loyalty points in one transaction.
- Verify a cash sale appears in customer sales history but does not increase the customer's receivable balance.
- Record a credit sale and a cash sale for the same customer; customer balance must include only the credit sale minus payments/returns, while total sales shows both.
- Return a cash sale: the return must be treated as a cash refund, not as a reduction of customer receivables; require a refund account when cash is due.
- Delete a cash sale without returns: linked income/account/stock effects are reversed and earned loyalty points are reversed exactly once.
- A cash sale with a recorded return must not be deletable; its return audit trail and balances remain intact.
- Verify existing CREDIT_SALE, PAYMENT, ADJUSTMENT and RETURN records retain their prior balances and behavior.
- Verify GapGPT remains the primary assistant provider and no provider/key setting is changed.


## Finalization and upgrade safety (2.5.14)
- Upgrade a real v4 database to v31 using the explicit migration chain; verify contacts, incomes, expenses, assets, debts, goals, checks, installments and reminders are unchanged.
- Also exercise migration paths v1->31, v2->31 and v3->31 using representative fixtures; confirm no destructive fallback is configured and all existing rows remain.
- Confirm legacy v4 bank_accounts / processed_sms tables are left untouched as unused extra tables; no SMS permission or receiver is enabled in the Play-Safe build.
- Verify Room creates the new cars, meal plans, food prices, budgets, periodic payments, market, gold, inventory, customer, returns and loyalty tables through their individual migrations.
- Ask the assistant about current Jalali-month budgets, recurring payments, account balances, gold holdings, food prices, meal plan costs, customer loyalty points/history, inventory, business transactions, assets, debts, goals, installments, checks and car services.
- Repeat assistant questions with AI accounting access disabled, assets disabled, goals disabled and meal suggestions disabled; confirm corresponding private sections are not sent in the prompt.
- Verify GapGPT remains the primary configured provider and both shared-proxy and personal-key assistant paths use the same permission-aware context builder.
- Verify assistant explanations never claim a database write unless the app's local action flow actually committed it.
- Verify versionCode 40 upgrades the installed app without uninstalling or clearing app data.


## Assistant business analytics completion (2.5.15)
- Ask the assistant for top-selling and lowest-profit products; verify figures match the business dashboard and exclude returned quantities/revenue.
- Ask which items are low/out of stock, slow-moving over 90 days, and due for reorder; verify suggested stock cover and reorder quantities are presented as estimates and only when the premium analytics entitlement is active.
- Ask about manual inventory corrections by product/reason; verify recent adjustment history and dates match the audit ledger.
- Ask for repeat customers (3+ purchases), at-risk customers (60+ days since last purchase with at least two purchases), and high-value customers; verify cash and credit sales are both counted and no phone/contact data is sent.
- Turn off AI accounting access and verify business/customer/inventory analytics and matching ledger history are omitted from the model context.
- Verify sales, profit and stock calculations account for returns and use the user's custom financial-period start.


## Premium entitlement consistency (2.5.16)
- With no active subscription and no personal AI key, ask the assistant for loyal/repeat customers, customers at risk of churn, and highest-value customers. The assistant must explain that advanced customer analytics requires Premium and must not receive or reveal the segmentation results.
- In the same free account, verify ordinary customer balances, sales totals, payments, receivables, and loyalty point balances remain available when AI accounting access is enabled.
- Activate Premium and repeat the three analytics questions; verify the assistant can answer using the same read-only customer ledger snapshot as the customer screen.
- Disable AI accounting access and verify both ordinary customer context and advanced customer analytics are omitted, regardless of Premium status.
- Confirm customer screen and assistant apply the same Premium entitlement; no customer, sale, ledger, or loyalty data is modified by these checks.
- Confirm GapGPT remains the primary provider and AI endpoint/key settings are unchanged.
- Verify versionCode 42 / versionName 2.5.16 upgrades 2.5.15 without uninstalling or clearing app data.
