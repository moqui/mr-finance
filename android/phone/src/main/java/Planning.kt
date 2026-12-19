package org.moqui.mrfinance

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

internal data class Goal(val name:String,val currency:String,val target:BigDecimal,val saved:BigDecimal,
    val due:String,val account:String?,val debt:Boolean){
    fun progress(accounts:List<Account>):BigDecimal? {
        if(account==null)return saved
        val balance=accounts.singleOrNull{it.id==account && it.balance.endsWith(" $currency")}
            ?.balance?.substringBefore(" ")?.toBigDecimalOrNull()?:return null
        return if(debt)(target-balance).coerceIn(BigDecimal.ZERO,target) else balance.max(BigDecimal.ZERO)
    }
    fun monthly(current:BigDecimal,now:YearMonth):BigDecimal {
        val months=ChronoUnit.MONTHS.between(now,YearMonth.parse(due)).plus(1).coerceAtLeast(1)
        return (target-current).max(BigDecimal.ZERO).divide(months.toBigDecimal(),2,RoundingMode.CEILING)
    }
}
internal data class Position(val name:String,val currency:String,val units:BigDecimal,val value:BigDecimal,
    val cost:BigDecimal?,val account:String?,val date:String)
internal data class Bill(val name:String,val currency:String,val amount:BigDecimal,val first:String,val interval:Int){
    fun dates(month:YearMonth):List<LocalDate>{
        val start=LocalDate.parse(first)
        val offset=ChronoUnit.MONTHS.between(YearMonth.from(start),month)
        if(offset<0)return emptyList()
        if(interval==0)return listOf(start.plusMonths(offset))
        if(interval==365)return if(offset%12L==0L)listOf(start.plusMonths(offset)) else emptyList()
        require(interval==7 || interval==14)
        val days=ChronoUnit.DAYS.between(start,month.atDay(1)).coerceAtLeast(0)
        val next=start.plusDays((days+interval-1)/interval*interval)
        return generateSequence(next){it.plusDays(interval.toLong())}.takeWhile{it<=month.atEndOfMonth()}.toList()
    }
}
internal data class Report(val totals:Summary,val byMerchant:Map<String,BigDecimal>,
    val byAccount:Map<String,BigDecimal>,val trend:List<Pair<YearMonth,BigDecimal>>,val populated:Set<YearMonth>)
internal fun Ledger.report(rows:List<Entry>,from:YearMonth,to:YearMonth,currency:String,query:String):Report{
    require(from<=to && ChronoUnit.MONTHS.between(from,to)<120)
    val totals=Summary()
    val merchants=mutableMapOf<String,BigDecimal>()
    val accounts=mutableMapOf<String,BigDecimal>()
    val months=rows.filter{r->
        val choice=choice(r)
        r.status=="Posted" && r.amount.endsWith(" $currency") && choice?.excluded!=true &&
            matchesQuery(r,query)
    }.groupBy{it.at.take(7)}
    val trend=generateSequence(from){it.plusMonths(1)}.takeWhile{it<=to}.map{m->
        val items=months[m.toString()].orEmpty()
        val s=calculate(items,m,currency)
        totals.income+=s.income
        s.spending.forEach{(k,v)->totals.add(k,v)}
        items.forEach{r->
            val n=r.amount.substringBefore(" ").toBigDecimalOrNull()?:return@forEach
            if(isIncome(n,choice(r)))return@forEach
            merchants[r.name]=(merchants[r.name]?:BigDecimal.ZERO)-n
            accounts[r.account]=(accounts[r.account]?:BigDecimal.ZERO)-n
        }
        m to (s.income-s.spent)
    }.toList()
    return Report(totals,merchants,accounts,trend,trend.map{it.first}.filter{it.toString() in months}.toSet())
}

internal data class ManualAsset(val name:String,val currency:String,val debt:Boolean,val values:Map<String,BigDecimal>){
    fun at(month:YearMonth):BigDecimal?{
        val last=values.keys.filter{it<=month.toString()}.maxOrNull()?:return null
        val amount=values.getValue(last)
        return if(debt)-amount else amount
    }
}
internal fun Ledger.adjustment(currency:String,month:YearMonth)=assets.values.filter{it.currency==currency}
    .sumOf{it.at(month)?:BigDecimal.ZERO}

internal fun Ledger.carry(rows:List<Entry>,month:YearMonth,currency:String):Map<String,BigDecimal>{
    val plan=plans["$month $currency"]?:return emptyMap()
    if(!plan.rollover)return emptyMap()
    val grouped=rows.groupBy{it.at.take(7)}
    val result=mutableMapOf<String,BigDecimal>()
    val active=plan.limits.keys.toMutableSet()
    var m=month
    while(active.isNotEmpty()){
        m=m.minusMonths(1)
        val previous=plans["$m $currency"]?:break
        active.retainAll(previous.limits.keys)
        val summary=calculate(grouped[m.toString()].orEmpty(),m,currency)
        for(k in active)result[k]=(result[k]?:BigDecimal.ZERO)+previous.limits.getValue(k)-(summary.spending[k]?:BigDecimal.ZERO)
        if(!previous.rollover)break
    }
    return result
}

// Detail screens resolve their selection again after a refresh or category edit.
internal enum class FlowKind { INCOME, SPENDING, NET, ACCOUNT, PENDING }
internal enum class GroupBy { CATEGORY, MERCHANT, ACCOUNT }
internal data class Selection(
    val from:YearMonth, val to:YearMonth, val kind:FlowKind,
    val group:GroupBy?=null, val name:String="", val query:String="", val accountId:String?=null, val through:LocalDate?=null
) {
    val title get()=name.ifBlank { when(kind) {
        FlowKind.INCOME -> "Income"
        FlowKind.SPENDING -> "Spending"
        FlowKind.NET -> "Net cash flow"
        FlowKind.PENDING -> "Pending"
        FlowKind.ACCOUNT -> "Account activity"
    } }
}
internal data class Detail(val entry:Entry,val amount:BigDecimal)
internal fun Ledger.matchesQuery(row:Entry,query:String):Boolean {
    if(query.isEmpty())return true
    val decision=choice(row)
    return listOfNotNull(row.name,row.account,decision?.category?:"Uncategorized",decision?.split,decision?.note)
        .any{it.contains(query,true)}
}

internal fun Ledger.details(rows:List<Entry>,currency:String,selection:Selection):List<Detail>{
    val first=selection.from.toString()
    val last=selection.to.toString()
    return rows.mapNotNull{row->
        if(selection.through!=null && row.at.take(10)>selection.through.toString())return@mapNotNull null
        if(row.at.take(7) !in first..last || !row.amount.endsWith(" $currency") ||
            !matchesQuery(row,selection.query))return@mapNotNull null
        val value=row.amount.substringBefore(' ').toBigDecimalOrNull()?:return@mapNotNull null
        if(selection.kind==FlowKind.ACCOUNT){
            val match=row.accountId?.let{it==selection.accountId}?: (row.account==selection.name)
            return@mapNotNull if(match)Detail(row,value) else null
        }
        val choice=choice(row)
        if(choice?.excluded==true)return@mapNotNull null
        if(selection.kind==FlowKind.PENDING)return@mapNotNull if(row.status=="Pending")Detail(row,value) else null
        if(row.status!="Posted")return@mapNotNull null
        val income=isIncome(value,choice)
        if(selection.kind==FlowKind.INCOME && !income || selection.kind==FlowKind.SPENDING && income)
            return@mapNotNull null
        val amount=when(selection.group){
            GroupBy.MERCHANT -> value.takeIf{row.name==selection.name}
            GroupBy.ACCOUNT -> value.takeIf{row.account==selection.name}
            GroupBy.CATEGORY -> {
                val amounts=Summary()
                allocate(amounts,value,choice)
                amounts.spending[selection.name]?.negate()
            }
            null -> value
        }
        amount?.let{Detail(row,it)}
    }.sortedByDescending{it.entry.at}
}

internal fun Ledger.incomeGroups(rows:List<Entry>,currency:String,selection:Selection,byAccount:Boolean):Map<String,BigDecimal> =
    details(rows,currency,selection.copy(kind=FlowKind.INCOME,group=null))
        .groupBy{if(byAccount)it.entry.account else it.entry.name}
        .mapValues{(_,items)->items.sumOf{it.amount}}

// Compare the same number of calendar days, clamping at the end of the shorter month.
internal data class Comparison(val from:LocalDate,val through:LocalDate,val currentEnd:LocalDate,val current:Summary,val previous:Summary){
    fun changes()=(current.spending.keys+previous.spending.keys).map{category->
        category to ((current.spending[category]?:BigDecimal.ZERO)-(previous.spending[category]?:BigDecimal.ZERO))
    }.filter{it.second.signum()!=0}.sortedByDescending{it.second.abs()}
}
internal fun Ledger.compare(rows:List<Entry>,month:YearMonth,currency:String,today:LocalDate):Comparison? {
    if(month>YearMonth.from(today))return null
    val prior=month.minusMonths(1)
    val currentEnd=if(month==YearMonth.from(today))today else month.atEndOfMonth()
    val previousEnd=if(month==YearMonth.from(today))today.minusMonths(1) else prior.atEndOfMonth()
    fun select(m:YearMonth,end:LocalDate)=rows.filter{it.at.startsWith("$m-") && it.at.take(10)<=end.toString() &&
        it.amount.endsWith(" $currency") && it.status=="Posted" && choice(it)?.excluded!=true}
    val previous=select(prior,previousEnd)
    val current=select(month,currentEnd)
    if(previous.isEmpty() || current.isEmpty())return null
    return Comparison(prior.atDay(1),previousEnd,currentEnd,calculate(current,month,currency),calculate(previous,prior,currency))
}
