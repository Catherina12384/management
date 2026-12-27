package com.phoenix.management;

import static java.math.RoundingMode.HALF_UP;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Calculates derived values and checks that the invoice adds up. */
@Component
public class InvoiceProcessor {

    public record Result(Invoice invoice, boolean needsReview, List<String> issues, String model) {
    }

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private final String shopGstin;

    public InvoiceProcessor(@Value("${shop.gstin}") String shopGstin) {
        this.shopGstin = shopGstin;
    }

    public Result process(Invoice in, String model) {
        var issues = new ArrayList<String>();
        if (blank(in.supplierName())) issues.add("Supplier name missing");
        if (blank(in.invoiceNumber())) issues.add("Invoice number missing");
        if (in.supplierGstin() == null
                || !in.supplierGstin().matches("\\d{2}[A-Z]{5}\\d{4}[A-Z][A-Z0-9]Z[A-Z0-9]"))
            issues.add("Supplier GSTIN looks wrong");
        if (!shopGstin.equals(in.buyerGstin())) issues.add("Buyer GSTIN is not this shop");
        try {
            LocalDate.parse(in.invoiceDate());
        } catch (RuntimeException e) {
            issues.add("Invoice date missing or unreadable");
        }

        var source = in.items() == null ? List.<Invoice.Item>of() : in.items();
        if (source.isEmpty()) issues.add("No items found");
        BigDecimal goods = source.stream().map(i -> zero(i.taxableValue()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal freight = zero(in.freight());
        boolean interState = zero(in.igst()).signum() > 0;
        BigDecimal expectedTax = BigDecimal.ZERO;
        var items = new ArrayList<Invoice.Item>();

        for (var i : source) {
            if (i.quantity() == null || i.quantity().signum() <= 0 || i.rateWithoutTax() == null
                    || i.taxableValue() == null || i.gstRate() == null) {
                issues.add("Incomplete item: " + i.name());
                items.add(i);
                continue;
            }
            if (i.hsn() == null || !i.hsn().matches("\\d{4,8}")) issues.add("Check HSN: " + i.name());

            BigDecimal factor = BigDecimal.ONE.add(i.gstRate().divide(HUNDRED));
            BigDecimal amount = i.quantity().multiply(i.rateWithoutTax())
                    .multiply(BigDecimal.ONE.subtract(zero(i.discountPercent()).divide(HUNDRED)));
            if (differs(amount, i.taxableValue(), 1)) issues.add("Qty x rate mismatch: " + i.name());

            // Freight is shared by item value
            BigDecimal share = goods.signum() == 0 ? BigDecimal.ZERO
                    : freight.multiply(i.taxableValue()).divide(goods, 4, HALF_UP);
            BigDecimal landed = i.taxableValue().add(share).divide(i.quantity(), 4, HALF_UP);
            expectedTax = expectedTax.add(i.taxableValue().add(share).multiply(factor.subtract(BigDecimal.ONE)));

            BigDecimal tax = money(i.taxableValue().multiply(factor.subtract(BigDecimal.ONE)));
            BigDecimal half = tax.divide(BigDecimal.TWO, 2, HALF_UP);
            BigDecimal withTax = i.rateWithTax() != null ? i.rateWithTax()
                    : money(i.rateWithoutTax().multiply(factor));

            items.add(new Invoice.Item(i.name(), i.hsn(), i.quantity(), i.unit(), i.serialNumbers(),
                    withTax, i.rateWithoutTax(), i.discountPercent(), i.taxableValue(), i.gstRate(),
                    interState ? BigDecimal.ZERO : half, interState ? BigDecimal.ZERO : half,
                    interState ? tax : BigDecimal.ZERO, i.taxableValue().add(tax),
                    landed, money(landed.multiply(factor))));
        }

        BigDecimal tax = zero(in.cgst()).add(zero(in.sgst())).add(zero(in.igst()));
        if (differs(expectedTax, tax, 2)) issues.add("GST amount mismatch");
        if (differs(zero(in.cgst()), zero(in.sgst()), 1)) issues.add("CGST and SGST differ");
        BigDecimal total = goods.add(freight).add(tax).add(zero(in.roundOff()));
        if (in.grandTotal() == null || differs(total, in.grandTotal(), 1))
            issues.add("Grand total mismatch");

        var out = new Invoice(in.supplierName(), in.supplierGstin(), in.supplierAddress(),
                in.supplierPhone(), in.buyerGstin(), in.invoiceNumber(), in.invoiceDate(), items,
                freight, in.cgst(), in.sgst(), in.igst(), in.roundOff(), in.grandTotal());
        return new Result(out, !issues.isEmpty(), issues, model);
    }

    private static boolean blank(String s) { return s == null || s.isBlank(); }
    private static BigDecimal zero(BigDecimal v) { return v == null ? BigDecimal.ZERO : v; }
    private static BigDecimal money(BigDecimal v) { return v.setScale(2, HALF_UP); }
    private static boolean differs(BigDecimal a, BigDecimal b, int tolerance) {
        return a.subtract(b).abs().compareTo(BigDecimal.valueOf(tolerance)) > 0;
    }
}
