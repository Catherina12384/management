package com.phoenix.management;

import java.math.BigDecimal;
import java.util.List;

public record Invoice(
        String supplierName, String supplierGstin, String supplierAddress, String supplierPhone,
        String buyerGstin, String invoiceNumber, String invoiceDate,
        List<Item> items,
        BigDecimal freight, BigDecimal cgst, BigDecimal sgst, BigDecimal igst,
        BigDecimal roundOff, BigDecimal grandTotal) {

    /** Fields after lineTotal and the tax amounts are calculated in Java, not by the AI. */
    public record Item(
            String name, String hsn, BigDecimal quantity, String unit, List<String> serialNumbers,
            BigDecimal rateWithTax, BigDecimal rateWithoutTax, BigDecimal discountPercent,
            BigDecimal taxableValue, BigDecimal gstRate,
            BigDecimal cgst, BigDecimal sgst, BigDecimal igst, BigDecimal lineTotal,
            BigDecimal landedUnitCost, BigDecimal landedUnitCostWithTax) {
    }
}
