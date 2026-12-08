package com.pierchala.desktopclient.report;

import com.lowagie.text.*;
import com.lowagie.text.Font;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.pierchala.desktopclient.model.LocalOrder;
import com.pierchala.synccore.model.CustomerDto;
import com.pierchala.synccore.model.OrderItemDto;

import java.awt.*;
import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.prefs.Preferences;

public class InvoicePdfGenerator {

    public static void generateInvoice(LocalOrder order, Optional<CustomerDto> customerOptional, File outputFile) throws Exception {
        Document document = new Document(PageSize.A4, 40, 40, 50, 50);
        PdfWriter.getInstance(document, new FileOutputStream(outputFile));
        document.open();

        Font titleFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 20, new Color(31, 41, 55));
        Font sectionFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 11, new Color(55, 65, 81));
        Font regularFont = FontFactory.getFont(FontFactory.HELVETICA, 10, Color.BLACK);
        Font boldFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Color.BLACK);
        Font tableaHeaderFont = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10, Color.WHITE);

        // Header
        Paragraph title = new Paragraph("INVOICE / FAKTURA VAT", titleFont);
        title.setSpacingAfter(6);
        document.add(title);

        String invoiceNumber = "INV-" + order.orderNumber();
        String issueDate = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE);
        Paragraph meta = new Paragraph(
                "Invoice No: " + invoiceNumber + "\n" +
                        "Order Reference: " + order.orderNumber() + "\n" +
                        "Issue Date: " + issueDate + "\n" +
                        "Order Status: " + order.status(),
                regularFont
        );
        meta.setSpacingAfter(20);
        document.add(meta);

        // Seller & buyer two-column table
        PdfPTable partiesTable = new PdfPTable(2);
        partiesTable.setWidthPercentage(100);
        partiesTable.setSpacingAfter(20);

        Preferences prefs = Preferences.userNodeForPackage(InvoicePdfGenerator.class);
        String sellerName = prefs.get("sellerName", "Offline-First Sync ERP Sp. z o. o.");
        String sellerTaxId = prefs.get("sellerTaxId", "PL-525-000-11-22");
        String sellerAddress = prefs.get("sellerAddress", "ul. Technologiczna 12, 59-220 Legnica");
        String sellerEmail = prefs.get("sellerEmail", "billing@sync-erp.local");

        PdfPCell sellerCell = new PdfPCell();
        sellerCell.setBorderColor(new Color(209, 213, 219));
        sellerCell.setPadding(10);
        sellerCell.addElement(new Paragraph("SELLER:", sectionFont));
        sellerCell.addElement(new Paragraph(
                sellerName + "\n" +
                        "Tax ID (NIP): " + sellerTaxId + "\n" +
                        sellerAddress + "\n" +
                        sellerEmail,
                regularFont
        ));

        PdfPCell buyerCell = new PdfPCell();
        buyerCell.setBorderColor((new Color(209, 213, 219)));
        buyerCell.setPadding(10);
        buyerCell.addElement(new Paragraph("BUYER:", sectionFont));

        if (customerOptional.isPresent()) {
            CustomerDto customer = customerOptional.get();
            buyerCell.addElement(new Paragraph(
                    customer.companyName() + "\n" +
                            "TAX ID (NIP): " + customer.taxId() + "\n" +
                            "City: " + customer.city() + "\n" +
                            "E-mail: " + customer.email(),
                    regularFont
            ));
        } else {
            buyerCell.addElement(new Paragraph(order.customerName() + "\n(Unregistered / Walk-in Customer)", regularFont));
        }
        partiesTable.addCell(sellerCell);
        partiesTable.addCell(buyerCell);
        document.add(partiesTable);

        // Line items table
        PdfPTable itemsTable = new PdfPTable(new float[]{4f, 1.2f, 1.8f, 2f});
        itemsTable.setWidthPercentage(100);
        itemsTable.setSpacingAfter(15);

        String[] headers = {"Product / Service", "Quantity", "Unit Price", "Line Total"};
        for (String headerText : headers) {
            PdfPCell headerCell = new PdfPCell(new Phrase(headerText, tableaHeaderFont));
            headerCell.setBackgroundColor(new Color(37, 99, 235));
            headerCell.setPadding(8);
            itemsTable.addCell(headerCell);
        }

        if (order.items() != null && !order.items().isEmpty()) {
            for (OrderItemDto item : order.items()) {
                itemsTable.addCell(createCell(item.productName(), regularFont, Element.ALIGN_LEFT));
                itemsTable.addCell(createCell(String.valueOf(item.quantity()), regularFont, Element.ALIGN_CENTER));
                itemsTable.addCell(createCell(item.unitPrice().toPlainString() + " PLN", regularFont, Element.ALIGN_RIGHT));
                itemsTable.addCell(createCell(item.calculateLineTotal().toPlainString() + " PLN", boldFont, Element.ALIGN_RIGHT));
            }
        } else {
            // Fallback row when order has a manual totalAmount without line items
            itemsTable.addCell(createCell("Order " + order.orderNumber() + "(Consolidated Service)", regularFont, Element.ALIGN_LEFT));
            itemsTable.addCell(createCell("1", regularFont, Element.ALIGN_CENTER));
            itemsTable.addCell(createCell(order.totalAmount().toPlainString() + " PLN", regularFont, Element.ALIGN_RIGHT));
            itemsTable.addCell(createCell(order.totalAmount().toPlainString() + " PLN", boldFont, Element.ALIGN_RIGHT));
        }

        document.add(itemsTable);

        // Summary total
        BigDecimal totalAmount = order.totalAmount();
        Paragraph totalParagraph = new Paragraph("TOTAL DUE: " + totalAmount.toPlainString() + " PLN", titleFont);
        totalParagraph.setAlignment(Element.ALIGN_RIGHT);
        totalParagraph.setSpacingBefore(10);
        document.add(totalParagraph);

        document.close();
    }

    private static PdfPCell createCell(String text, Font font, int alignment) {
        PdfPCell cell = new PdfPCell(new Phrase(text, font));
        cell.setPadding(7);
        cell.setHorizontalAlignment(alignment);
        cell.setBorderColor(new Color(229, 231, 235));
        return cell;
    }
}
