package com.phoenix.management;

import java.math.BigDecimal;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

public record Invoice(
        String documentType,
        String supplierName, String supplierGstin, String supplierAddress, String supplierPhone,
        String buyerGstin, String invoiceNumber, String invoiceDate,
        List<Item> items,
        BigDecimal freight, BigDecimal cgst, BigDecimal sgst, BigDecimal igst,
        BigDecimal roundOff, BigDecimal grandTotal,
        BigDecimal taxableTotal, BigDecimal taxTotal,
        // Filled by the model, then merged into the items
        @JsonInclude(JsonInclude.Include.NON_NULL) List<TaxRow> taxRows) {

    /** One HSN row of the tax table at the bottom of the invoice. */
    public record TaxRow(String hsn, BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst,
            BigDecimal igst, BigDecimal taxAmount) {
    }

    /**
     * amount comes from the top table's Amount column. taxableValue to taxAmount come from the
     * bottom tax table (they include the item's share of freight). The rest is calculated.
     */
    public record Item(
            String name, String hsn, BigDecimal quantity,
            BigDecimal rateWithTax, BigDecimal rateWithoutTax, BigDecimal discountPercent,
            BigDecimal amount, BigDecimal gstRate, String category,
            BigDecimal taxableValue, BigDecimal cgst, BigDecimal sgst, BigDecimal igst,
            BigDecimal taxAmount, BigDecimal lineTotal,
            BigDecimal landedUnitCost, BigDecimal landedUnitCostWithTax) {
    }
}