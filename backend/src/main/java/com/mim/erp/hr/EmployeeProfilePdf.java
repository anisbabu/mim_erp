package com.mim.erp.hr;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.PageSize;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * One-page employee bio-data sheet, English or Bangla — numbered fields each on their own
 * underlined line, in the style of the classic hand-filled "জীবন বৃত্তান্ত" form.
 */
final class EmployeeProfilePdf {

    private static final Color RULE = new Color(0x99, 0x99, 0x99);

    private EmployeeProfilePdf() {}

    private static String money(BigDecimal b) {
        return "Tk " + String.format("%,.2f", (b == null ? BigDecimal.ZERO : b).setScale(2, RoundingMode.HALF_UP));
    }

    /** One numbered line: "N.  Label :" then the value sitting on an underline. */
    private static void numberedRow(Document doc, PdfKit kit, int n, String label, String value, float[] colW) throws Exception {
        PdfPTable row = new PdfPTable(new float[]{colW[0], colW[1]});
        row.setWidthPercentage(100);
        row.setSpacingAfter(10f);
        PdfPCell l = kit.cell(n + ".  " + label + " :", true, 10, Color.BLACK, Element.ALIGN_LEFT, colW[0], 0f);
        l.setBorder(Rectangle.NO_BORDER);
        l.setVerticalAlignment(Element.ALIGN_BOTTOM);
        PdfPCell v = kit.cell(value, false, 10, Color.BLACK, Element.ALIGN_LEFT, colW[1], 0f);
        v.setBorder(Rectangle.BOTTOM);
        v.setBorderColor(RULE);
        v.setPaddingBottom(2f);
        v.setVerticalAlignment(Element.ALIGN_BOTTOM);
        row.addCell(l); row.addCell(v);
        doc.add(row);
    }

    static byte[] render(Employee e, String shopName, boolean bn) {
        try {
            Document doc = new Document(PageSize.A4, 56, 56, 46, 46);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            PdfKit.printActualSize(writer);
            doc.open();
            PdfKit kit = new PdfKit(bn, doc, writer);

            doc.add(kit.title("MIM ENTERPRISE", 15, Color.BLACK, Element.ALIGN_CENTER, 0, 4));
            doc.add(kit.para(kit.l("Employee's Profile of"), true, false, 14, Color.BLACK, Element.ALIGN_CENTER, 0, 2));

            String name = kit.name(e.getNameBn(), e.getName());
            doc.add(kit.para(name, true, false, 12.5f, Color.BLACK, Element.ALIGN_CENTER, 0, 12));
            String[][] bioRows = {
                {"Name", name},
                {"Father's name", e.getFatherName()},
                {"Mother's name", e.getMotherName()},
                {"Permanent address", e.getPermanentAddress()},
                {"Present address", e.getPresentAddress()},
                {"Date of birth", PdfKit.date(e.getDob())},
                {"Religion", e.getReligion()},
                {"Nationality", e.getNationality()},
                {"Blood group", e.getBloodGroup()},
                {"Height", e.getHeight()},
                {"NID", e.getNid()},
                {"Mobile", e.getMobile()},
                {"Emergency contact", e.getEmergencyContact()},
                {"Educational qualification", e.getEducationalQualification()},
                {"Job experience", e.getJobExperience()},
            };
            float[] colW = kit.cols(1.6f, 3.6f);
            int n = 1;
            for (String[] r : bioRows) {
                if (r[1] == null || r[1].isBlank()) continue;
                numberedRow(doc, kit, n++, kit.l(r[0]), r[1], colW);
            }

            // ---- employment & salary (company-side info, not part of the hand-filled bio-data) ----
            String designation = kit.name(e.getDesignationBn(), e.getDesignation());
            doc.add(kit.para(kit.l("Employment & salary"), true, false, 11, Color.BLACK, Element.ALIGN_LEFT, 10, 4));
            String[][] workRows = {
                {"Employee code", e.getCode()},
                {"Designation", designation},
                {"Shop", shopName},
                {"Joining date", PdfKit.date(e.getJoiningDate())},
                {"Exit date", PdfKit.date(e.getExitDate())},
                {"Status", kit.l(e.isActive() ? "Active" : "Inactive")},
                {"Basic salary", money(e.getBasicSalary())},
                {"Daily Conveyance / Tiffin (Per Day)", money(e.getDailyConveyance())},
                {"Transport allowance", money(e.getTransport())},
                {"Gross salary", money(e.getGrossSalary())},
            };
            for (String[] r : workRows) {
                if (r[1] == null || r[1].isBlank()) continue;
                numberedRow(doc, kit, n++, kit.l(r[0]), r[1], colW);
            }

            PdfPTable sign = new PdfPTable(new float[]{1f, 1f});
            sign.setWidthPercentage(100);
            sign.setSpacingBefore(40);
            PdfPCell sigCell = kit.cell(kit.l("Employee signature & date"), true, 9, Color.BLACK, Element.ALIGN_CENTER, kit.pageWidth() / 2, 0);
            sigCell.setBorder(Rectangle.TOP);
            sigCell.setBorderColor(Color.BLACK);
            sigCell.setPaddingTop(4);
            PdfPCell blank = new PdfPCell();
            blank.setBorder(Rectangle.NO_BORDER);
            sign.addCell(sigCell);
            sign.addCell(blank);
            doc.add(sign);

            doc.close();
            return out.toByteArray();
        } catch (Exception e2) {
            throw new ApiException("Failed to generate employee profile");
        }
    }
}
