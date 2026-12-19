# From a balance to an explanation

A user who already linked a bank needs to answer three questions.
How much did I keep? What changed? Which transactions explain the number?

## Reference flows

In [Monarch’s mobile Cash Flow screens](https://mobbin.com/flows/1791a7f8-5d92-43d7-814a-8fd251028c1c?tab=screens),
a monthly overview leads to a breakdown, then a total, average and dated transactions.
[Mobile filters](https://mobbin.com/flows/7316be7d-a6b8-4cee-985d-d1a6eb49eb08?tab=screens)
make the selected criteria visible and let the user clear them together.
[Monarch Reports](https://help.monarch.com/hc/en-us/articles/21846787088916-Using-Reports)
also connects chart selections to the underlying transactions and supports saving a filtered view.

## Connected account walkthrough

| User question | Earlier Android behavior | Current path |
|---|---|---|
| How much did I keep? | Shortcuts pushed cash flow below the first screen. | Open Dashboard. Check net worth, then net cash flow, income and spending. Tap a total. |
| What changed? | Monthly net amounts left the comparison to the user. | Open Cash flow. Compare spending with the previous month. Tap a category under What changed. |
| Who paid me? | Reports grouped expenses only. | Open Reports. Choose Income sources and group by merchant or account. |
| Which transactions made this total? | Report rows ended at the amount. Category taps searched free text. | Tap a group. Check the period, count, average and exact rows. Back restores the report. |
| Did I overspend? | Category search could match unrelated notes or merchant names. | Tap a budget category. The detail shows its allocated spending after refunds. |
| Is this charge final? | Posted and pending rows appeared together. | Open Transactions. Choose Pending, Posted or Excluded. Tap Clear all to reset. |
| Where did this purchase go? | A recent purchase opened a search for its merchant. | Tap the purchase on Dashboard. Inspect the original amount, category, split and note. |
| Why is this account different? | Account names could match another account. | Tap an account to see the selected month. Linked records match by account ID. |

## How to read the numbers

- The current month compares saved activity through today with the corresponding day last month. Shorter months end on their last day.
- Earlier months compare full calendar months. The comparison needs posted activity in both periods. Partial imports can still distort it.
- The largest three changes use the absolute difference in category spending. A discontinued category opens its previous period.
- Net cash flow includes posted income less spending. Pending items and confirmed exclusions stay outside the calculation.
- A $12 purchase split into $8 for Meals and $4 for Travel contributes $4 to Travel. Tap the row to edit all $12.
- A categorized refund reduces spending. An unreviewed credit counts as income. Review transfers and refunds before using the savings rate.
- Search selects whole transactions. Opening a category then limits each matching transaction to that category’s share.
- Reports use the selected currency. The app never adds amounts in different currencies.
- Account activity can include pending and excluded entries. An account balance can also include transactions outside the selected period.

## Remaining differences

[Monarch’s dashboard](https://help.monarch.com/hc/en-us/articles/360058127551-Customizing-Your-Dashboard)
supports rearranging and hiding widgets. This dashboard has a fixed order.
[Monarch Cash Flow](https://help.monarch.com/hc/en-us/articles/20504904768020-Cash-Flow)
also has group views and a flow diagram. The Android view uses monthly bars, named categories and merchant lists.

The app still lacks saved reports, arbitrary date ranges, tag and amount filters, and a combined Personal and Company report.
Recurring forecasts, investments, budgets and goals have separate screens. This change preserves their storage and connection behavior.
