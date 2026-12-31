package com.maliar.pro.bankconnect

enum class IranianBankCategory { BANK, FOREIGN_BANK, CREDIT_INSTITUTION, DIGITAL_BRAND }

data class IranianBank(
    val id: String,
    val name: String,
    val aliases: List<String> = emptyList(),
    val note: String = "",
    val parentBankId: String? = null,
    val category: IranianBankCategory = IranianBankCategory.BANK
)

/** Display directory only: this is not a claim that every row is an independent licensed bank. */
object IranianBankDirectory {
    val banks: List<IranianBank> = listOf(
        IranianBank("melli", "بانک ملی ایران", listOf("بانک ملی", "bankmelli", "melli", "آینده", "bankayandeh", "موسسه نور", "مؤسسه اعتباری نور"), "نام‌های قدیمی بانک آینده و مؤسسه نور به بانک ملی نگاشت می‌شوند."),
        IranianBank("sepah", "بانک سپه", listOf("بانک سپه", "banksepah", "قوامین", "انصار", "حکمت ایرانیان", "مهر اقتصاد", "کوثر"), "نام بانک‌های ادغام‌شده قدیمی سپه به‌عنوان نام مستعار نگهداری می‌شوند."),
        IranianBank("keshavarzi", "بانک کشاورزی", listOf("بانک کشاورزی", "bankkeshavarzi")),
        IranianBank("maskan", "بانک مسکن", listOf("بانک مسکن", "bankmaskan")),
        IranianBank("sanat-madan", "بانک صنعت و معدن", listOf("بانک صنعت و معدن")),
        IranianBank("tosee-saderat", "بانک توسعه صادرات ایران", listOf("بانک توسعه صادرات")),
        IranianBank("post", "پست بانک ایران", listOf("پست بانک", "postbank")),
        IranianBank("tosee-taavon", "بانک توسعه تعاون", listOf("بانک توسعه تعاون")),
        IranianBank("saderat", "بانک صادرات ایران", listOf("بانک صادرات", "banksaderat")),
        IranianBank("refah", "بانک رفاه کارگران", listOf("بانک رفاه", "bankrefah")),
        IranianBank("tejarat", "بانک تجارت", listOf("بانک تجارت", "banktejarat")),
        IranianBank("mellat", "بانک ملت", listOf("بانک ملت", "bankmellat")),
        IranianBank("sina", "بانک سینا", listOf("بانک سینا", "banksina")),
        IranianBank("karafarin", "بانک کارآفرین", listOf("بانک کارآفرین", "bankkarafarin")),
        IranianBank("saman", "بانک سامان", listOf("بانک سامان", "banksaman")),
        IranianBank("blubank", "بلوبانک", listOf("بلوبانک", "بلو بانک", "blubank"), parentBankId = "saman", category = IranianBankCategory.DIGITAL_BRAND),
        IranianBank("eghtesad-novin", "بانک اقتصاد نوین", listOf("بانک اقتصاد نوین")),
        IranianBank("parsian", "بانک پارسیان", listOf("بانک پارسیان", "bankparsian")),
        IranianBank("pasargad", "بانک پاسارگاد", listOf("بانک پاسارگاد", "bankpasargad")),
        IranianBank("vipaad", "ویپاد", listOf("ویپاد", "vipaad"), parentBankId = "pasargad", category = IranianBankCategory.DIGITAL_BRAND),
        IranianBank("sarmayeh", "بانک سرمایه", listOf("بانک سرمایه")),
        IranianBank("shahr", "بانک شهر", listOf("بانک شهر", "bankshahr")),
        IranianBank("day", "بانک دی", listOf("بانک دی", "bankday")),
        IranianBank("gardeshgari", "بانک گردشگری", listOf("بانک گردشگری")),
        IranianBank("iran-zamin", "بانک ایران زمین", listOf("بانک ایران زمین")),
        IranianBank("middle-east", "بانک خاورمیانه", listOf("بانک خاورمیانه", "middle east bank")),
        IranianBank("mehr-iran", "بانک قرض‌الحسنه مهر ایران", listOf("بانک مهر ایران", "mehr iran")),
        IranianBank("resalat", "بانک قرض‌الحسنه رسالت", listOf("بانک رسالت", "bankresalat")),
        IranianBank("iran-venezuela", "بانک مشترک ایران و ونزوئلا", listOf("بانک ایران ونزوئلا", "بانک مشترک ایران و ونزوئلا", "iran venezuela")),
        IranianBank("melal", "مؤسسه اعتباری ملل", listOf("مؤسسه اعتباری ملل", "موسسه اعتباری ملل", "مؤسسه ملل", "ملل"), category = IranianBankCategory.CREDIT_INSTITUTION),
        IranianBank("iran-europe", "بانک تجارتی ایران و اروپا", listOf("بانک ایران و اروپا", "eih bank", "iran europe"), category = IranianBankCategory.FOREIGN_BANK)
    )

    fun find(bankId: String): IranianBank? = banks.firstOrNull { it.id == bankId }

    fun detect(text: String): IranianBank? {
        val normalized = normalize(text)
        // A named digital brand is more specific than its parent bank in a combined SMS.
        val brandedMatches = banks.filter { bank ->
            bank.parentBankId != null && bank.aliases.any { alias ->
                val key = normalize(alias)
                key.length >= 4 && normalized.contains(key)
            }
        }
        if (brandedMatches.size == 1) return brandedMatches.single()
        val matches = banks.filter { bank ->
            bank.aliases.any { alias ->
                val key = normalize(alias)
                key.length >= 4 && normalized.contains(key)
            } || normalized.contains(normalize(bank.name))
        }
        return matches.distinctBy { it.id }.singleOrNull()
    }

    fun normalize(value: String): String = value
        .replace('ي', 'ی')
        .replace('ك', 'ک')
        .lowercase()
        .filter { it.isLetterOrDigit() }
}
