package org.moqui.mrfinance

import org.junit.Assert.*
import org.junit.Test
import java.time.YearMonth
import java.math.BigDecimal

class InsightsTest {
    private val m=YearMonth.of(2028,3)
    private val scope=Selection(m.minusMonths(1),m,FlowKind.SPENDING)
    private val shop=Entry("2028-03-04","Card","Shop","-70 USD","Posted","a","1")
    private val rows=listOf(shop,
        shop.copy(at="2028-02-01",id="b",name="Return",amount="10 USD"),
        shop.copy(id="c",name="Shop Plus",amount="-2 USD",accountId="2"),
        shop.copy(id="d",name="Salary",amount="1000 USD"),
        shop.copy(id="e",status="Pending"),shop.copy(id="f",amount="-50 EUR"),
        shop.copy(id="g",at="2028-01-31"),shop.copy(id="h",name="Transfer"))
    private val ledger=Ledger(edits=mutableMapOf(
        "a" to Decision("Food",split="Supplies",portion=20.toBigDecimal()),
        "b" to Decision("Food"),"c" to Decision("Pet Food",note="Food"),
        "h" to Decision("",excluded=true)))

    @Test fun everyGroupReconcilesIncludingSplitsCreditsAndFilters(){
        for(query in listOf("","Food","Shop","Salary","Card","Supplies")){
            val report=ledger.report(rows,scope.from,m,"USD",query)
            val filtered=scope.copy(query=query)
            for((group,amounts) in mapOf(GroupBy.CATEGORY to report.totals.spending,
                GroupBy.ACCOUNT to report.byAccount,GroupBy.MERCHANT to report.byMerchant)){
                for((name,expected) in amounts){
                    val details=ledger.details(rows,"USD",filtered.copy(group=group,name=name))
                    assertEquals(expected,-details.sumOf{it.amount})
                }
            }
            assertEquals(report.totals.income,ledger.details(rows,"USD",filtered.copy(kind=FlowKind.INCOME)).sumOf{it.amount})
            assertEquals(report.trend.sumOf{it.second},ledger.details(rows,"USD",filtered.copy(kind=FlowKind.NET)).sumOf{it.amount})
        }
    }

    @Test fun exactMatchesIgnoreNamesInNotesAndSimilarMerchants(){
        val food=ledger.details(rows,"USD",scope.copy(group=GroupBy.CATEGORY,name="Food"))
        assertEquals(listOf("a","b"),food.map{it.entry.id})
        assertEquals(listOf("-50","10"),food.map{it.amount.toPlainString()})
        assertEquals("a",ledger.details(rows,"USD",scope.copy(group=GroupBy.MERCHANT,name="Shop")).single().entry.id)
        assertEquals("c",ledger.details(rows,"USD",scope.copy(kind=FlowKind.ACCOUNT,name="Card",accountId="2")).single().entry.id)
        assertEquals("e",ledger.details(rows,"USD",scope.copy(kind=FlowKind.PENDING)).single().entry.id)
        assertEquals(mapOf("Salary" to BigDecimal("1000")),ledger.incomeGroups(rows,"USD",scope,false))
    }

    @Test fun comparesSameDaysAndRequiresSavedHistory(){
        val more=rows+shop.copy(at="2028-02-20",id="later",amount="-5000 USD")
        val comp=ledger.compare(more,m,"USD",m.atDay(10))!!
        assertEquals("2028-02-10",comp.through.toString())
        assertEquals("-10",comp.previous.spent.toPlainString())
        assertEquals("72",comp.current.spent.toPlainString())
        assertEquals("Food" to BigDecimal("60"),comp.changes().first())
        assertEquals("2028-02-29",ledger.compare(more,m,"USD",m.atEndOfMonth())!!.through.toString())
        assertNull(ledger.compare(listOf(shop),m,"USD",m.atDay(10)))
        assertNull(ledger.compare(more,m,"USD",m.minusMonths(1).atDay(10)))
    }
}
