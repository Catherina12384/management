package com.phoenix.management;

import java.math.BigDecimal;
import static java.math.RoundingMode.HALF_UP;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Calculates derived values and checks that the invoice adds up. */
@Component
public class InvoiceProcessor {

    public record Result(Invoice invoice, boolean needsReview, boolean awaitingTaxInvoice,
            List<String> issues, String model) {
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    // Verified names by GSTIN. Moves to the database later.
    private static final Map<String, String> SUPPLIERS = Map.of("33AZXPG1407D1ZN", "Lap Solution");
    private static final String GSTIN_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private final String shopGstin;

    public InvoiceProcessor(@Value("${shop.gstin}") String shopGstin) {
        this.shopGstin = shopGstin;
    }

    public Result process(Invoice in, String model) {
        var issues = new ArrayList<String>();
        String supplier = in.supplierGstin() == null ? in.supplierName()
                : SUPPLIERS.getOrDefault(in.supplierGstin(), in.supplierName());
        if (blank(supplier)) issues.add("Supplier name missing");
        if (blank(in.invoiceNumber())) issues.add("Invoice number missing");
        if (in.supplierGstin() == null
                || !in.supplierGstin().matches("\\d{2}[A-Z]{5}\\d{4}[A-Z][A-Z0-9]Z[A-Z0-9]")
                || !checksumOk(in.supplierGstin()))
            issues.add("Supplier GSTIN looks wrong");
        if (!shopGstin.equals(in.buyerGstin())) issues.add("Buyer GSTIN is not this shop");
        try {
            LocalDate.parse(in.invoiceDate());
        } catch (RuntimeException e) {
            issues.add("Invoice date missing or unreadable");
        }

        var source = in.items() == null ? List.<Invoice.Item>of() : in.items();
        if (source.isEmpty()) issues.add("No items found");
        // Some invoices print the tax table with an HSN column, others only with totals
        var hsnRows = in.taxRows() == null ? List.<Invoice.TaxRow>of()
                : in.taxRows().stream().filter(r -> r.hsn() != null && !r.hsn().isBlank()).toList();
        source = hsnRows.isEmpty() ? spreadTotals(source, in) : mergeTaxRows(source, hsnRows, issues);
        BigDecimal goods = source.stream().map(i -> zero(i.amount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal freight = zero(in.freight());
        BigDecimal expectedTax = BigDecimal.ZERO;
        BigDecimal taxableSum = BigDecimal.ZERO;
        BigDecimal taxSum = BigDecimal.ZERO;
        var items = new ArrayList<Invoice.Item>();

        for (var i : source) {
            if (i.category() == null || "Other".equals(i.category())
                    || !Categories.ALL.contains(i.category()))
                issues.add("Check category: " + i.name());
            if (i.hsn() == null || !i.hsn().matches("\\d{4,8}")) issues.add("Check HSN: " + i.name());
            taxableSum = taxableSum.add(zero(i.taxableValue()));
            taxSum = taxSum.add(zero(i.taxAmount()));

            BigDecimal gst = i.gstRate() != null && isHalfRate(i.gstRate())
                    ? i.gstRate().multiply(BigDecimal.TWO) : i.gstRate();
            BigDecimal paid = BigDecimal.ONE.subtract(zero(i.discountPercent()).divide(HUNDRED));
            BigDecimal withoutTax = i.rateWithoutTax();
            BigDecimal withTax = i.rateWithTax();
            boolean countable = i.quantity() != null && i.quantity().signum() > 0
                    && i.amount() != null && paid.signum() > 0;
            // Amount / quantity gives the figure printed in the Rate column
            if (withoutTax == null && countable)
                withoutTax = i.amount().divide(i.quantity().multiply(paid), 2, HALF_UP);

            if (!countable || withoutTax == null || gst == null) {
                issues.add("Incomplete item: " + i.name());
                items.add(copy(i, withTax, withoutTax, gst, null, null, null));
                continue;
            }
            BigDecimal rate = gst.divide(HUNDRED);
            BigDecimal factor = BigDecimal.ONE.add(rate);
            if (differs(i.quantity().multiply(withoutTax).multiply(paid), i.amount(), 1)) {
                // Was the tax-inclusive rate read as the rate before tax?
                BigDecimal before = withoutTax.divide(factor, 2, HALF_UP);
                if (!differs(i.quantity().multiply(before).multiply(paid), i.amount(), 1)) {
                    withTax = withoutTax;
                    withoutTax = i.amount().divide(i.quantity().multiply(paid), 2, HALF_UP);
                } else {
                    issues.add("Qty x rate mismatch: " + i.name());
                }
            }
            // A tax-inclusive rate can't be the same as or below the rate before tax
            if (withTax == null || (rate.signum() > 0 && withTax.compareTo(withoutTax) <= 0))
                withTax = money(withoutTax.multiply(factor));

            // Freight is shared by item value
            BigDecimal share = goods.signum() == 0 ? BigDecimal.ZERO
                    : freight.multiply(i.amount()).divide(goods, 4, HALF_UP);
            BigDecimal withFreight = i.amount().add(share);
            expectedTax = expectedTax.add(withFreight.multiply(rate));
            if (i.taxableValue() == null || i.taxAmount() == null)
                issues.add("Tax details missing: " + i.name());
            else {
                if (differs(withFreight, i.taxableValue(), 1))
                    issues.add("Taxable value does not match amount: " + i.name());
                if (differs(zero(i.cgst()).add(zero(i.sgst())).add(zero(i.igst())), i.taxAmount(), 1))
                    issues.add("Tax split does not add up: " + i.name());
            }
            BigDecimal landed = withFreight.divide(i.quantity(), 4, HALF_UP);
            BigDecimal lineTotal = i.taxableValue() == null || i.taxAmount() == null ? null
                    : i.taxableValue().add(i.taxAmount());
            items.add(copy(i, withTax, withoutTax, gst, lineTotal, landed, money(landed.multiply(factor))));
        }

        if (differs(taxableSum, zero(in.taxableTotal()), 1))
            issues.add("Item taxable values do not add up to the taxable value total");
        if (differs(taxSum, zero(in.taxTotal()), 1))
            issues.add("Item tax amounts do not add up to the total tax amount");

        BigDecimal tax = zero(in.cgst()).add(zero(in.sgst())).add(zero(in.igst()));
        if (differs(expectedTax, tax, 2)) issues.add("GST amount mismatch");
        if (differs(zero(in.cgst()), zero(in.sgst()), 1)) issues.add("CGST and SGST differ");
        BigDecimal total = goods.add(freight).add(tax).add(zero(in.roundOff()));
        if (in.grandTotal() == null || differs(total, in.grandTotal(), 1))
            issues.add("Grand total mismatch");

        if (in.taxableTotal() == null || differs(goods.add(freight), in.taxableTotal(), 1))
            issues.add("Item amounts plus freight do not match the taxable value total");
        if (in.taxTotal() == null || differs(tax, in.taxTotal(), 1))
            issues.add("CGST, SGST and IGST do not match the total tax amount");

        var out = new Invoice(in.documentType(), supplier, in.supplierGstin(),
                in.supplierAddress(), in.supplierPhone(), in.buyerGstin(), in.invoiceNumber(),
                in.invoiceDate(), items, freight, in.cgst(), in.sgst(), in.igst(), in.roundOff(),
                in.grandTotal(), in.taxableTotal(), in.taxTotal(),
                null);
        return new Result(out, !issues.isEmpty(), "DELIVERY_NOTE".equals(in.documentType()) && tax.signum() == 0,
                issues, model);
    }

    /** Puts each HSN row of the tax table on its items, split by amount if several share it. */
    private static List<Invoice.Item> mergeTaxRows(List<Invoice.Item> items,
            List<Invoice.TaxRow> rows, List<String> issues) {
        if (rows == null || rows.isEmpty()) return items; // already merged, as on re-check
        for (var r : rows)
            if (items.stream().noneMatch(i -> r.hsn() != null && r.hsn().equals(i.hsn())))
                issues.add("No item for HSN tax row " + r.hsn());
        return items.stream().map(i -> {
            var row = rows.stream().filter(r -> r.hsn() != null && r.hsn().equals(i.hsn()))
                    .findFirst().orElse(null);
            if (row == null) return i;
            BigDecimal group = items.stream().filter(o -> i.hsn().equals(o.hsn()))
                    .map(o -> zero(o.amount())).reduce(BigDecimal.ZERO, BigDecimal::add);
            if (group.signum() == 0) return i;
            BigDecimal part = zero(i.amount()).divide(group, 8, HALF_UP);
            return new Invoice.Item(i.name(), i.hsn(), i.quantity(), i.rateWithTax(),
                    i.rateWithoutTax(), i.discountPercent(), i.amount(), i.gstRate(), i.category(),
                    money(zero(row.taxableValue()).multiply(part)), money(zero(row.cgst()).multiply(part)),
                    money(zero(row.sgst()).multiply(part)), money(zero(row.igst()).multiply(part)),
                    money(zero(row.taxAmount()).multiply(part)), null, null, null);
        }).toList();
    }

    /** No HSN column, one item: the invoice's tax totals are that item's tax details. */
    private static List<Invoice.Item> spreadTotals(List<Invoice.Item> items, Invoice in) {
        BigDecimal goods = items.stream().map(i -> zero(i.amount()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal weights = items.stream().map(i -> zero(i.amount()).multiply(zero(i.gstRate())))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        // With several items, leave the fields blank so they are flagged instead of estimated
        if (items.size() != 1) return items;
        if (goods.signum() == 0 || in.taxableTotal() == null || in.taxTotal() == null) return items;
        return items.stream().map(i -> {
            if (i.taxableValue() != null || i.taxAmount() != null) return i;
            BigDecimal part = zero(i.amount()).divide(goods, 8, HALF_UP);
            BigDecimal taxPart = weights.signum() == 0 ? part
                    : zero(i.amount()).multiply(zero(i.gstRate())).divide(weights, 8, HALF_UP);
            return new Invoice.Item(i.name(), i.hsn(), i.quantity(), i.rateWithTax(),
                    i.rateWithoutTax(), i.discountPercent(), i.amount(), i.gstRate(), i.category(),
                    money(in.taxableTotal().multiply(part)), money(zero(in.cgst()).multiply(taxPart)),
                    money(zero(in.sgst()).multiply(taxPart)), money(zero(in.igst()).multiply(taxPart)),
                    money(in.taxTotal().multiply(taxPart)), null, null, null);
        }).toList();
    }

    private static Invoice.Item copy(Invoice.Item i, BigDecimal withTax, BigDecimal withoutTax,
            BigDecimal gst, BigDecimal lineTotal, BigDecimal landed, BigDecimal landedWithTax) {
        return new Invoice.Item(i.name(), i.hsn(), i.quantity(), withTax, withoutTax,
                i.discountPercent(), i.amount(), gst, i.category(), i.taxableValue(), i.cgst(),
                i.sgst(), i.igst(), i.taxAmount(), lineTotal, landed, landedWithTax);
    }

    /** The last character of a GSTIN is calculated from the other 14, so misreads are caught. */
    private static boolean checksumOk(String gstin) {
        int sum = 0;
        for (int i = 0; i < 14; i++) {
            int product = GSTIN_CHARS.indexOf(gstin.charAt(i)) * (i % 2 == 0 ? 1 : 2);
            sum += product / 36 + product % 36;
        }
        return GSTIN_CHARS.charAt((36 - sum % 36) % 36) == gstin.charAt(14);
    }

    private static boolean isHalfRate(BigDecimal v) {
        return List.of("2.5", "6", "9", "14", "20").stream()
                .anyMatch(h -> v.compareTo(new BigDecimal(h)) == 0);
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static BigDecimal zero(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
    private static BigDecimal money(BigDecimal v) { return v.setScale(2, HALF_UP); }
    private static boolean differs(BigDecimal a, BigDecimal b, int tolerance) {
        return a.subtract(b).abs().compareTo(BigDecimal.valueOf(tolerance)) > 0;
    }
}