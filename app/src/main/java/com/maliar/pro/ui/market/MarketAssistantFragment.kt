package com.maliar.pro.ui.market

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.maliar.pro.R
import com.maliar.pro.database.*
import com.maliar.pro.utils.MarketBackendClient
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Local-first Market Assistant. Built without a screen-level XML layout, but every
 * styled widget (cards/buttons/section header) is inflated from a tiny dedicated XML
 * resource with `style="@style/Widget.MaliarPro.*"` set declaratively. This is the
 * standard, guaranteed-safe way to apply those style resources to a view - unlike the
 * `ContextThemeWrapper(context, styleRes)` "style-as-theme-overlay" trick this fragment
 * used previously, which is not guaranteed to satisfy Material Components' internal
 * theme/attribute checks on every OEM build and was the suspected cause of a crash the
 * moment this screen opened.
 */
class MarketAssistantFragment : Fragment() {
    private val manager by lazy { MarketAssistantManager(requireContext()) }
    private val businessManager by lazy { BusinessManager(requireContext()) }
    private lateinit var productsBox: LinearLayout
    private var products: List<MarketProduct> = emptyList()
    private var inventoryByName: Map<String, ProductInventory> = emptyMap()
    private var marketPriceByProductId: Map<Long, Pair<Double, String>> = emptyMap()

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        return try {
            buildScreen(inflater)
        } catch (t: Throwable) {
            // Never let a styling/inflation problem on this screen crash the whole app -
            // fall back to a minimal, unstyled but fully functional screen instead.
            android.util.Log.e("MarketAssistantFragment", "Falling back to plain layout", t)
            buildFallbackScreen()
        }
    }

    private fun buildScreen(inflater: android.view.LayoutInflater): View {
        val scroll = ScrollView(requireContext())
        val root = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 28, 32, 48) }

        root.addView(heroCard(inflater, root))
        root.addView(actionsCard(inflater, root), LinearLayout.LayoutParams(-1, -2).apply { topMargin = 16 })
        root.addView(sectionHeader(inflater, root, "کالاهای ثبت‌شده"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = 20 })
        productsBox = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        root.addView(productsBox)
        scroll.addView(root); return scroll
    }

    /** Plain-widget fallback with no custom styles at all, so this screen can never hard-crash. */
    private fun buildFallbackScreen(): View {
        val scroll = ScrollView(requireContext())
        val root = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 28, 32, 48) }
        root.addView(TextView(requireContext()).apply { text = "قیمت کالاها"; textSize = 22f; setTypeface(null, 1) })
        root.addView(TextView(requireContext()).apply { text = "قیمت‌های دستی، سابقه خرید شما و قیمت‌های بررسی‌شده بازار."; setPadding(0, 8, 0, 18) })
        listOf(
            "🔎 جستجوی قیمت بازار (روی همه کالاها)" to { searchAllProducts() },
            "📈 بیشترین افزایش و کاهش قیمت" to { showMarketMovers() },
            "📦 کالاهای من" to { showAddProduct() },
            "🤖 مشاور خرید" to { chooseProduct { showAdvice(it) } }
        ).forEach { (label, action) ->
            root.addView(Button(requireContext()).apply { text = label; setOnClickListener { action() } }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 })
        }
        root.addView(TextView(requireContext()).apply { text = "کالاهای ثبت‌شده"; textSize = 18f; setTypeface(null, 1); setPadding(0, 18, 0, 8) })
        productsBox = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        root.addView(productsBox)
        scroll.addView(root); return scroll
    }

    private fun heroCard(inflater: android.view.LayoutInflater, parent: ViewGroup): MaterialCardView {
        val cardView = inflater.inflate(R.layout.view_market_hero_card, parent, false) as MaterialCardView
        val content = cardView.findViewById<LinearLayout>(R.id.marketHeroContent)
        content.addView(TextView(requireContext()).apply { text = "قیمت کالاها"; textSize = 22f; setTypeface(null, 1); setTextColor(themeColor(R.color.text_primary)) })
        content.addView(TextView(requireContext()).apply { text = "اول قیمت خودتان، سپس سابقه خرید و در صورت درخواست بازار."; setTextColor(themeColor(R.color.text_secondary)); setPadding(0, 6, 0, 0) })
        return cardView
    }

    private fun actionsCard(inflater: android.view.LayoutInflater, parent: ViewGroup): MaterialCardView {
        val cardView = inflater.inflate(R.layout.view_market_card, parent, false) as MaterialCardView
        val content = cardView.findViewById<LinearLayout>(R.id.marketCardContent)
        listOf(
            "🔎 جستجوی قیمت بازار (روی همه کالاها)" to { searchAllProducts() },
            "📈 بیشترین افزایش و کاهش قیمت" to { showMarketMovers() },
            "📦 کالاهای من" to { showAddProduct() },
            "🤖 مشاور خرید" to { chooseProduct { showAdvice(it) } }
        ).forEachIndexed { index, (label, action) ->
            val button = inflater.inflate(if (index == 0) R.layout.view_market_button_primary else R.layout.view_market_button_secondary, content, false) as MaterialButton
            button.text = label
            button.setOnClickListener { action() }
            content.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (index == 0) 0 else 10 })
        }
        return cardView
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewLifecycleOwner.lifecycleScope.launch { manager.syncExistingBusinessPurchases() }
        viewLifecycleOwner.lifecycleScope.launch {
            manager.products().collectLatest { items ->
                products = items
                // Rehydrate the latest persisted market quote for every card. Without
                // this, quotes were saved in Room but only appeared until the screen
                // was left, making it look as if the previous search had disappeared.
                val latest = mutableMapOf<Long, Pair<Double, String>>()
                items.forEach { product ->
                    manager.quotes(product.id).first().firstOrNull()?.let { quote ->
                        latest[product.id] = quote.price to quote.source
                    }
                }
                marketPriceByProductId = latest
                renderProducts()
            }
        }
        // Surfacing current stock right on each row is what makes a "خرید کالا" entry from
        // the accounting screen visibly show up here immediately, instead of only silently
        // adjusting an account balance the person has to go check separately.
        viewLifecycleOwner.lifecycleScope.launch { businessManager.getInventory().collectLatest { items -> inventoryByName = items.associateBy { it.name.trim().lowercase() }; renderProducts() } }
    }

    private fun renderProducts() {
        productsBox.removeAllViews()
        if (products.isEmpty()) { productsBox.addView(TextView(requireContext()).apply { text = "هنوز کالایی ثبت نشده است."; setTextColor(themeColor(R.color.text_secondary)) }); return }
        val inflater = android.view.LayoutInflater.from(requireContext())
        products.forEach { p ->
            val row = try {
                val cardView = inflater.inflate(R.layout.view_market_transaction_card, productsBox, false) as MaterialCardView
                val content = cardView.findViewById<LinearLayout>(R.id.marketTransactionContent)
                content.addView(TextView(requireContext()).apply { text = p.name; textSize = 16f; setTypeface(null, 1); setTextColor(themeColor(R.color.text_primary)) })
                val meta = listOf(p.category, p.brand, p.model).filter { it.isNotBlank() }.joinToString(" · ")
                if (meta.isNotBlank()) content.addView(TextView(requireContext()).apply { text = meta; setTextColor(themeColor(R.color.text_secondary)); setPadding(0, 4, 0, 0) })
                inventoryByName[p.name.trim().lowercase()]?.takeIf { it.quantity != 0.0 }?.let { stock ->
                    content.addView(TextView(requireContext()).apply {
                        text = "موجودی: ${if (stock.quantity == stock.quantity.toLong().toDouble()) stock.quantity.toLong().toString() else stock.quantity.toString()} عدد · میانگین بهای خرید ${com.maliar.pro.utils.CurrencyFormatter.format(stock.averageUnitCost)}"
                        setTextColor(themeColor(R.color.text_secondary)); textSize = 12f; setPadding(0, 4, 0, 0)
                    })
                }
                marketPriceByProductId[p.id]?.let { (price, source) ->
                    content.addView(TextView(requireContext()).apply {
                        text = "🔎 قیمت بازار: ${com.maliar.pro.utils.CurrencyFormatter.format(price)} · $source"
                        setTextColor(themeColor(R.color.text_secondary)); textSize = 12f; setPadding(0, 4, 0, 0)
                    })
                }
                cardView
            } catch (t: Throwable) {
                android.util.Log.e("MarketAssistantFragment", "Falling back to plain product row", t)
                TextView(requireContext()).apply { text = listOf(p.name, p.category, p.brand, p.model).filter { it.isNotBlank() }.joinToString(" · ") }
            }
            row.setOnClickListener { showMarket(p) }
            row.setOnLongClickListener { showProductOptions(p); true }
            productsBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 10 })
        }
        if (products.isNotEmpty()) productsBox.addView(TextView(requireContext()).apply { text = "برای ویرایش یا حذف، روی کالا نگه دارید."; setTextColor(themeColor(R.color.text_secondary)); textSize = 12f; setPadding(4, 6, 0, 0) })
    }

    private fun sectionHeader(inflater: android.view.LayoutInflater, parent: ViewGroup, label: String): TextView =
        TextView(requireContext(), null, 0, R.style.TextAppearance_MaliarPro_SectionHeader).apply { text = label }
    private fun themeColor(colorRes: Int) = androidx.core.content.ContextCompat.getColor(requireContext(), colorRes)

    private fun field(box: LinearLayout, hint: String, value: String = ""): EditText = EditText(requireContext()).also { it.hint = hint; it.setText(value); box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 }) }
    private fun showAddProduct() { val box = form(); val name = field(box, "نام کالا *"); val category = field(box, "دسته‌بندی"); val brand = field(box, "برند"); val model = field(box, "مدل"); val barcode = field(box, "بارکد"); AlertDialog.Builder(requireContext()).setTitle("کالای جدید").setView(box).setNegativeButton("لغو", null).setPositiveButton("ذخیره") { _, _ -> if (name.text.isNotBlank()) viewLifecycleOwner.lifecycleScope.launch { manager.addProduct(name.text.toString(), category.text.toString(), brand.text.toString(), model.text.toString(), barcode.text.toString()) } else toast("نام کالا الزامی است.") }.show() }
    private fun showProductOptions(product: MarketProduct) {
        AlertDialog.Builder(requireContext()).setTitle(product.name)
            .setItems(arrayOf("✏️ ویرایش", "🗑️ حذف", "لغو")) { _, index ->
                when (index) {
                    0 -> showEditProduct(product)
                    1 -> AlertDialog.Builder(requireContext()).setTitle("حذف کالا")
                        .setMessage("«${product.name}» و تمام قیمت‌ها/خریدهای ثبت‌شده برای آن حذف شود؟")
                        .setNegativeButton("لغو", null)
                        .setPositiveButton("حذف") { _, _ -> viewLifecycleOwner.lifecycleScope.launch { manager.deleteProduct(product.id); toast("«${product.name}» حذف شد.") } }
                        .show()
                }
            }.show()
    }
    private fun showEditProduct(product: MarketProduct) {
        val box = form()
        val name = field(box, "نام کالا *", product.name)
        val category = field(box, "دسته‌بندی", product.category)
        val brand = field(box, "برند", product.brand)
        val model = field(box, "مدل", product.model)
        val barcode = field(box, "بارکد", product.barcode)
        AlertDialog.Builder(requireContext()).setTitle("ویرایش کالا").setView(box).setNegativeButton("لغو", null)
            .setPositiveButton("ذخیره") { _, _ ->
                if (name.text.isNotBlank()) viewLifecycleOwner.lifecycleScope.launch { manager.updateProduct(product, name.text.toString(), category.text.toString(), brand.text.toString(), model.text.toString(), barcode.text.toString()) }
                else toast("نام کالا الزامی است.")
            }.show()
    }
    private fun showMarket(product: MarketProduct) {
        val box = form()
        val insight = TextView(requireContext()).apply { setTextColor(themeColor(R.color.text_secondary)); setPadding(0, 0, 0, 12) }
        box.addView(insight)
        val quotesBox = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        box.addView(quotesBox)
        box.addView(TextView(requireContext()).apply { text = "«دریافت قیمت آنلاین» ترب و دیجی‌کالا را جست‌وجو می‌کند و اگر نتیجه‌ای نداشتند، از جست‌وجوی وب مدل هوش مصنوعی (جست‌وجوی وب) کمک می‌گیرد."; setTextColor(themeColor(R.color.text_secondary)); setPadding(0, 0, 0, 12) })
        box.addView((android.view.LayoutInflater.from(requireContext()).inflate(R.layout.view_market_button_secondary, box, false) as MaterialButton).apply {
            text = "دریافت قیمت آنلاین"
            setOnClickListener {
                viewLifecycleOwner.lifecycleScope.launch {
                    val result = MarketBackendClient.search(requireContext(), product.name, "retail")
                    when {
                        result.quotes.isNotEmpty() -> { result.quotes.filter { it.price > 0 }.forEach { manager.addQuote(product.id, it.source, it.priceType.uppercase(), it.price, it.min, it.max, it.confidence, it.sourceUrl) }; toast("${result.quotes.size} قیمت بازار ثبت شد.") }
                        result.errorMessage != null -> toast(result.errorMessage!!)
                        else -> toast("نتیجه‌ای پیدا نشد؛ ممکن است ترب/دیجی‌کالا موقتاً این جست‌وجو را مسدود کرده باشند یا نام کالا خیلی خاص باشد.")
                    }
                }
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
        val priceType = Spinner(requireContext()).also {
            it.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, arrayOf("قیمت خرده", "قیمت عمده"))
            box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 })
        }
        val price = field(box, "قیمت دستی (تومان)"); val source = field(box, "منبع (مثلاً ترب یا فروشنده)")
        AlertDialog.Builder(requireContext()).setTitle(product.name).setView(box).setNeutralButton("ثبت خرید") { _, _ -> showPurchase(product) }.setNegativeButton("لغو", null).setPositiveButton("ثبت قیمت") { _, _ ->
            val amount = price.text.toString().cleanNumber()
            if (amount != null && amount.isFinite() && amount > 0.0) {
                val kind = if (priceType.selectedItemPosition == 0) "RETAIL" else "WHOLESALE"
                viewLifecycleOwner.lifecycleScope.launch { manager.addQuote(product.id, source.text.toString().ifBlank { "ثبت دستی" }, kind, amount) }
            } else toast("قیمت معتبر و بزرگ‌تر از صفر وارد کنید.")
        }.show()
        viewLifecycleOwner.lifecycleScope.launch {
            val purchases = manager.purchaseHistory(product)
            val quotes = manager.quotes(product.id).first()
            val last = purchases.firstOrNull()?.purchasePrice
            val validPurchases = purchases.filter { it.purchasePrice.isFinite() && it.purchasePrice > 0.0 && it.quantity.isFinite() && it.quantity > 0.0 }
            val totalQuantity = validPurchases.sumOf { it.quantity }
            val totalCost = validPurchases.sumOf { it.purchasePrice * it.quantity }
            val weightedAverage = (totalCost / totalQuantity).takeIf { totalQuantity.isFinite() && totalQuantity > 0.0 && totalCost.isFinite() && it.isFinite() && it > 0.0 }
            val latest = quotes.firstOrNull()
            val retailTrend = MarketPriceTrendCalculator.calculate(quotes, "RETAIL")
            val wholesaleTrend = MarketPriceTrendCalculator.calculate(quotes, "WHOLESALE")
            val retailAnomaly = MarketPriceAnomalyDetector.detect(quotes, "RETAIL")
            val wholesaleAnomaly = MarketPriceAnomalyDetector.detect(quotes, "WHOLESALE")
            val retailWeek = MarketPricePeriodComparisonCalculator.compare(quotes, "RETAIL", MarketPricePeriodComparisonCalculator.WEEK_MS)
            val retailMonth = MarketPricePeriodComparisonCalculator.compare(quotes, "RETAIL", MarketPricePeriodComparisonCalculator.MONTH_MS)
            val wholesaleWeek = MarketPricePeriodComparisonCalculator.compare(quotes, "WHOLESALE", MarketPricePeriodComparisonCalculator.WEEK_MS)
            val wholesaleMonth = MarketPricePeriodComparisonCalculator.compare(quotes, "WHOLESALE", MarketPricePeriodComparisonCalculator.MONTH_MS)
            val profitEstimate = MarketPriceProfitEstimator.estimate(purchases, quotes)
            quotesBox.removeAllViews()
            quotes.filter { it.price > 0 }.forEach { quote ->
                val row = TextView(requireContext()).apply {
                    text = "${quote.source} · ${quote.price.toLong()} تومان · ${quote.priceType}\n" +
                        if (quote.sourceUrl.isBlank()) "لینک منبع موجود نیست" else "مشاهده لینک فروشگاه"
                    setPadding(0, 8, 0, 8)
                    setTextColor(themeColor(R.color.text_secondary))
                    if (quote.sourceUrl.isNotBlank()) setOnClickListener {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(quote.sourceUrl))) }
                    }
                }
                quotesBox.addView(row)
            }
            insight.text = buildString {
                if (last != null) append("آخرین خرید شما: ${last.toLong()} تومان\n")
                if (weightedAverage != null) append("میانگین موزون بهای خرید: ${weightedAverage.toLong()} تومان\n")
                if (latest != null) append("آخرین بررسی بازار: ${latest.price.toLong()} تومان · ${latest.source}\n")
                appendTrend("روند قیمت خرده", retailTrend)
                appendTrend("روند قیمت عمده", wholesaleTrend)
                appendAnomaly("هشدار قیمت خرده", retailAnomaly)
                appendAnomaly("هشدار قیمت عمده", wholesaleAnomaly)
                appendPeriod("تغییر هفتگی خرده", retailWeek)
                appendPeriod("تغییر ماهانه خرده", retailMonth)
                appendPeriod("تغییر هفتگی عمده", wholesaleWeek)
                appendPeriod("تغییر ماهانه عمده", wholesaleMonth)
                appendProfitEstimate(profitEstimate)
                append("روند قیمت بازار از ثبت‌های معتبر و هم‌نوع محاسبه می‌شود؛ حاشیه سود جداگانه و فقط به‌صورت تخمینی از بهای خرید و آخرین قیمت خرده ثبت‌شده به دست می‌آید.\n")
                append("پیشنهاد قیمت فروش/خرید تقریبی است و با شهر، برند و فروشگاه تغییر می‌کند.")
            }
        }
    }
    private fun StringBuilder.appendPeriod(label: String, comparison: MarketPricePeriodComparison?) {
        if (comparison == null) {
            append("$label: سابقه کافی در هر دو بازه وجود ندارد.\n")
            return
        }
        val direction = when {
            comparison.change > 0.0 -> "افزایش"
            comparison.change < 0.0 -> "کاهش"
            else -> "بدون تغییر"
        }
        val amount = com.maliar.pro.utils.CurrencyFormatter.format(kotlin.math.abs(comparison.change), "")
        val percent = String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(comparison.changePercent))
        append("$label: $direction $amount تومان ($percent٪) · از ${comparison.previousQuote.price.toLong()} به ${comparison.currentQuote.price.toLong()} تومان\n")
    }

    private fun StringBuilder.appendProfitEstimate(estimate: MarketPriceProfitEstimate?) {
        if (estimate == null) {
            append("حاشیه سود ناخالص تخمینی: برای محاسبه، سابقه خرید معتبر و قیمت خرده بازار لازم است.\n")
            return
        }
        val cost = com.maliar.pro.utils.CurrencyFormatter.format(estimate.weightedUnitCost, "")
        val market = com.maliar.pro.utils.CurrencyFormatter.format(estimate.retailMarketPrice, "")
        val profit = com.maliar.pro.utils.CurrencyFormatter.format(kotlin.math.abs(estimate.grossProfitPerUnit), "")
        val margin = String.format(java.util.Locale.US, "%.1f", estimate.grossMarginPercent)
        val note = if (estimate.grossProfitPerUnit >= 0.0) "فاصله مثبت" else "قیمت بازار پایین‌تر از بهای خرید"
        val outcome = if (estimate.grossProfitPerUnit < 0.0) "کسری" else "مازاد"
        append("بهای خرید میانگین وزنی: $cost تومان · قیمت خرده بازار: $market تومان\n")
        append("حاشیه سود ناخالص تخمینی: $margin٪ · $note ($outcome $profit تومان به‌ازای هر واحد). این سود واقعی معامله نیست و هزینه‌های جانبی/قیمت فروش ثبت‌شده را لحاظ نمی‌کند.\n")
    }

    private fun StringBuilder.appendAnomaly(label: String, anomaly: MarketPriceAnomaly?) {
        if (anomaly == null) {
            append("$label: جهش غیرعادی تأیید نشده است؛ برای هشدار مطمئن حداقل پنج سابقه قبلی لازم است.\n")
            return
        }
        val direction = if (anomaly.direction == MarketPriceAnomaly.Direction.ABOVE) "بالاتر" else "پایین‌تر"
        val percent = String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(anomaly.deviationPercent))
        append("⚠️ $label: قیمت جدید $percent٪ $direction از میانه پنج ثبت قبلی است؛ بررسی منبع و صحت قیمت پیشنهاد می‌شود.\n")
    }

    private fun StringBuilder.appendTrend(label: String, trend: MarketPriceTrend?) {
        if (trend == null) {
            append("$label: سابقه کافی نیست (حداقل دو قیمت معتبر لازم است).\n")
            return
        }
        val direction = when (trend.direction) {
            MarketPriceTrend.Direction.UP -> "افزایش"
            MarketPriceTrend.Direction.DOWN -> "کاهش"
            MarketPriceTrend.Direction.STABLE -> "بدون تغییر"
        }
        val delta = com.maliar.pro.utils.CurrencyFormatter.format(kotlin.math.abs(trend.change), "")
        val percent = String.format(java.util.Locale.US, "%.1f", kotlin.math.abs(trend.changePercent))
        append("$label: $direction $delta تومان (${percent}٪) · از ${trend.previousPrice.toLong()} به ${trend.currentPrice.toLong()} تومان\n")
    }

    private fun showPurchase(product: MarketProduct) {
        val box = form()
        val price = field(box, "قیمت خرید هر واحد (تومان) *")
        val quantity = field(box, "تعداد", "1")
        val supplier = field(box, "فروشنده")
        AlertDialog.Builder(requireContext()).setTitle("ثبت خرید: ${product.name}").setView(box)
            .setNegativeButton("لغو", null)
            .setPositiveButton("ذخیره") { _, _ ->
                val p = price.text.toString().cleanNumber()
                val rawQuantity = quantity.text.toString().trim()
                val q = if (rawQuantity.isEmpty()) 1.0 else rawQuantity.cleanNumber()
                if (p != null && p.isFinite() && p > 0.0 && q != null && q.isFinite() && q > 0.0) {
                    viewLifecycleOwner.lifecycleScope.launch { manager.addPurchase(product.id, p, q, supplier.text.toString()) }
                } else toast("قیمت و تعداد باید عدد معتبر و بزرگ‌تر از صفر باشند.")
            }.show()
    }
    private fun showSources() {
        viewLifecycleOwner.lifecycleScope.launch {
            val list = manager.sources().first()
            val box = form()
            box.addView(TextView(requireContext()).apply { text = "منابع عمده و خرده"; textSize = 16f; setTypeface(null, 1); setTextColor(themeColor(R.color.text_primary)) })
            if (list.isEmpty()) {
                box.addView(TextView(requireContext()).apply { text = "هنوز منبعی ثبت نشده است."; setTextColor(themeColor(R.color.text_secondary)); setPadding(0, 8, 0, 12) })
            } else {
                list.forEach { src ->
                    val row = LinearLayout(requireContext()).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 8, 0, 8) }
                    val info = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; layoutParams = LinearLayout.LayoutParams(0, -2, 1f) }
                    val kindLabel = if (src.priceType == "WHOLESALE") "عمده" else "خرده"
                    info.addView(TextView(requireContext()).apply { text = "${if (src.isEnabled) "" else "❌ (غیرفعال) "}${src.name}"; setTypeface(null, 1); setTextColor(themeColor(R.color.text_primary)) })
                    info.addView(TextView(requireContext()).apply { text = "$kindLabel · ${src.url}"; setTextColor(themeColor(R.color.text_secondary)); textSize = 12f })
                    row.addView(info)
                    row.addView(TextView(requireContext()).apply { text = "✏️"; textSize = 18f; setPadding(20, 0, 20, 0); setOnClickListener { showEditSource(src) } })
                    row.addView(TextView(requireContext()).apply { text = "🗑️"; textSize = 18f; setOnClickListener {
                        AlertDialog.Builder(requireContext()).setTitle("حذف منبع").setMessage("«${src.name}» حذف شود؟").setNegativeButton("لغو", null)
                            .setPositiveButton("حذف") { _, _ -> viewLifecycleOwner.lifecycleScope.launch { manager.deleteSource(src.id); toast("«${src.name}» حذف شد.") } }.show()
                    } })
                    box.addView(row)
                }
            }
            box.addView(TextView(requireContext()).apply { text = "برای جست‌وجوی خودکار، آدرس کانال تلگرام را به‌صورت t.me/channel وارد کنید (فقط کانال‌های عمومی)."; setTextColor(themeColor(R.color.text_secondary)); setPadding(0, 12, 0, 10) })
            val name = field(box, "نام منبع *"); val url = field(box, "آدرس کانال (t.me/channel) یا لینک منبع *")
            val kind = Spinner(requireContext()).also { it.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, arrayOf("عمده", "خرده")); box.addView(it) }
            val scroller = ScrollView(requireContext()).apply { addView(box) }
            AlertDialog.Builder(requireContext()).setTitle("منابع عمده و خرده").setView(scroller)
                .setNeutralButton("ثبت پیام فروشنده") { _, _ -> showPasteMessage() }
                .setNegativeButton("بستن", null)
                .setPositiveButton("افزودن منبع") { _, _ -> if (name.text.isNotBlank() && url.text.isNotBlank()) viewLifecycleOwner.lifecycleScope.launch { manager.addSource(name.text.toString(), url.text.toString(), if (kind.selectedItemPosition == 0) "WHOLESALE" else "RETAIL") } else toast("نام و آدرس الزامی است.") }
                .show()
        }
    }
    private fun showEditSource(source: MarketSource) {
        val box = form()
        val name = field(box, "نام منبع *", source.name)
        val url = field(box, "آدرس کانال یا لینک منبع *", source.url)
        val kind = Spinner(requireContext()).also {
            it.adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_dropdown_item, arrayOf("عمده", "خرده"))
            it.setSelection(if (source.priceType == "WHOLESALE") 0 else 1)
            box.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 8 })
        }
        var enabled = source.isEnabled
        val enabledToggle = CheckBox(requireContext()).apply { text = "فعال (در جست‌وجوی آنلاین استفاده شود)"; isChecked = enabled; setOnCheckedChangeListener { _, checked -> enabled = checked } }
        box.addView(enabledToggle)
        AlertDialog.Builder(requireContext()).setTitle("ویرایش منبع").setView(box).setNegativeButton("لغو", null)
            .setPositiveButton("ذخیره") { _, _ ->
                if (name.text.isNotBlank() && url.text.isNotBlank()) viewLifecycleOwner.lifecycleScope.launch { manager.updateSource(source, name.text.toString(), url.text.toString(), if (kind.selectedItemPosition == 0) "WHOLESALE" else "RETAIL", enabled) }
                else toast("نام و آدرس الزامی است.")
            }.show()
    }
    private fun showPasteMessage() { chooseProduct { product -> val box = form(); val message = field(box, "متن پیام فروشنده"); AlertDialog.Builder(requireContext()).setTitle("خواندن پیام فروشنده").setView(box).setNegativeButton("لغو", null).setPositiveButton("استخراج و ثبت") { _, _ -> val prices = MarketAssistantManager.pricesFromText(message.text.toString()); if (prices.isEmpty()) toast("قیمت قابل تشخیصی پیدا نشد.") else viewLifecycleOwner.lifecycleScope.launch { prices.forEach { manager.addQuote(product.id, "پیام فروشنده", "WHOLESALE", it, prices.minOrNull(), prices.maxOrNull(), .45) }; toast("${prices.size} قیمت ثبت شد.") } }.show() } }
    private fun showAdvice(product: MarketProduct) { viewLifecycleOwner.lifecycleScope.launch {
        val purchases = manager.purchaseHistory(product)
        val quotes = manager.quotes(product.id).first()
        AlertDialog.Builder(requireContext()).setTitle("مشاور خرید: ${product.name}")
            .setMessage(MarketAssistantManager.recommendation(purchases, quotes)).setPositiveButton("متوجه شدم", null).show()
    } }
    private fun chooseProduct(action: (MarketProduct) -> Unit) { if (products.isEmpty()) { toast("ابتدا یک کالا ثبت کنید."); return }; AlertDialog.Builder(requireContext()).setTitle("انتخاب کالا").setItems(products.map { it.name }.toTypedArray()) { _, i -> action(products[i]) }.show() }

    private fun showMarketMovers() {
        if (products.isEmpty()) { toast("ابتدا یک کالا ثبت کنید."); return }
        toast("در حال مقایسه تغییرات قیمت کالاها…")
        viewLifecycleOwner.lifecycleScope.launch {
            data class Mover(val productName: String, val type: String, val trend: MarketPriceTrend)
            val movers = mutableListOf<Mover>()
            for (product in products) {
                val quotes = manager.quotes(product.id).first()
                val retail = MarketPriceTrendCalculator.calculate(quotes, "RETAIL")
                val wholesale = MarketPriceTrendCalculator.calculate(quotes, "WHOLESALE")
                if (retail != null) movers += Mover(product.name, "خرده", retail)
                if (wholesale != null) movers += Mover(product.name, "عمده", wholesale)
            }
            val increases = movers.filter { it.trend.changePercent > 0.0 }.sortedByDescending { it.trend.changePercent }.take(5)
            val decreases = movers.filter { it.trend.changePercent < 0.0 }.sortedBy { it.trend.changePercent }.take(5)
            val message = buildString {
                append("بیشترین افزایش قیمت (بر اساس دو ثبت معتبر اخیر):\n")
                if (increases.isEmpty()) append("موردی با افزایش ثبت‌شده وجود ندارد.\n")
                increases.forEachIndexed { index, item ->
                    append("${index + 1}. ${item.productName} · ${item.type}: +${String.format(java.util.Locale.US, "%.1f", item.trend.changePercent)}٪\n")
                }
                append("\nبیشترین کاهش قیمت:\n")
                if (decreases.isEmpty()) append("موردی با کاهش ثبت‌شده وجود ندارد.\n")
                decreases.forEachIndexed { index, item ->
                    append("${index + 1}. ${item.productName} · ${item.type}: ${String.format(java.util.Locale.US, "%.1f", item.trend.changePercent)}٪\n")
                }
                if (movers.isEmpty()) append("\nبرای رتبه‌بندی هر کالا حداقل دو قیمت معتبر از یک نوع (خرده یا عمده) لازم است.")
                append("\nاین رتبه‌بندی فقط سوابق قیمت را می‌خواند و هیچ داده‌ای را تغییر نمی‌دهد.")
            }
            AlertDialog.Builder(requireContext()).setTitle("بیشترین تغییرات قیمت بازار").setMessage(message).setPositiveButton("بستن", null).show()
        }
    }

    /** Checks every saved product's market price (retail only: Torob + Digikala, then the
     *  جست‌وجوی وب web-search fallback if those come back empty - same automatic chain
     *  MarketBackendClient.search always runs, just fired for the whole list instead of
     *  one product at a time) and writes the best result straight onto each product's
     *  card, instead of opening a dialog per item. Runs sequentially (not in parallel) and
     *  stops as soon as the shared daily AI quota is hit, rather than firing every
     *  remaining request into the same wall - the quota is shared across every AI feature
     *  in the app (chat assistant, gold analysis, market search), so a big product list
     *  can otherwise exhaust it in a single tap. */
    private fun searchAllProducts() {
        if (products.isEmpty()) { toast("ابتدا یک کالا ثبت کنید."); return }
        toast("در حال بررسی قیمت بازار برای ${products.size} کالا…")
        viewLifecycleOwner.lifecycleScope.launch {
            val updated = marketPriceByProductId.toMutableMap()
            var found = 0; var checked = 0; var quotaMessage: String? = null
            for (p in products) {
                val result = MarketBackendClient.search(requireContext(), p.name, "retail")
                checked++
                val best = result.quotes.filter { it.price > 0 }.maxByOrNull { it.confidence }
                if (best != null) { manager.addQuote(p.id, best.source, best.priceType.uppercase(), best.price, best.min, best.max, best.confidence, best.sourceUrl); updated[p.id] = best.price to best.source; found++ }
                if (result.error == "ai_daily_limit_reached") { quotaMessage = result.errorMessage; break }
            }
            marketPriceByProductId = updated
            renderProducts()
            toast(when {
                quotaMessage != null -> "$quotaMessage (تا اینجا $found از $checked کالای بررسی‌شده پیدا شد؛ ${products.size - checked} کالای باقی‌مانده بررسی نشد.)"
                found > 0 -> "برای $found از ${products.size} کالا قیمت بازار پیدا شد."
                else -> "برای هیچ‌کدام قیمتی پیدا نشد. اتصال اینترنت یا آدرس سرور را بررسی کنید؛ جزئیات خطا در logcat ثبت می‌شود."
            })
        }
    }
    private fun form() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 0, 36, 0) }
    private fun String.cleanNumber(): Double? = replace(",", "").replace("٫", "").map { if (it in '۰'..'۹') ('0'.code + it.code - '۰'.code).toChar() else it }.joinToString("").toDoubleOrNull()
    private fun toast(message: String) = Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
}
