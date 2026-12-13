package com.mim.erp.hr;

import com.lowagie.text.Document;
import com.lowagie.text.Element;
import com.lowagie.text.Image;
import com.lowagie.text.PageSize;
import com.lowagie.text.Rectangle;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import com.mim.erp.common.ApiException;
import com.mim.erp.common.PdfKit;
import com.mim.erp.common.PictureStore;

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

    static byte[] render(Employee e, String shopName, PictureStore.Picture photo, boolean bn) {
        try {
            Document doc = new Document(PageSize.A4, 56, 56, 46, 46);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            PdfWriter writer = PdfWriter.getInstance(doc, out);
            PdfKit.printActualSize(writer);
            doc.open();
            PdfKit kit = new PdfKit(bn, doc, writer);

            if (photo != null) {   // passport-size box, top right, clear of the centred titles
                Image img = Image.getInstance(photo.data());
                img.scaleToFit(70, 84);
                img.setAbsolutePosition(doc.right() - img.getScaledWidth(), PageSize.A4.getHeight() - 20 - img.getScaledHeight());
                img.setBorder(Rectangle.BOX); img.setBorderWidth(0.6f); img.setBorderColor(RULE);
                doc.add(img);
            }
            doc.add(kit.title("MIM ENTERPRISE", 15, Color.BLACK, Element.ALIGN_CENTER, 0, 0));
            doc.add(kit.title(kit.l("Employee's Profile of"), 14, Color.BLACK, Element.ALIGN_CENTER, 0, 2));

            String name = kit.name(e.getNameBn(), e.getName());
            doc.add(kit.title(name, false, 12.5f, Color.BLACK, Element.ALIGN_CENTER, 0, 10));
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
                boolean blank = r[1] == null || r[1].isBlank();
                if (blank && !r[0].equals("Mobile")) continue;
                numberedRow(doc, kit, n++, kit.l(r[0]), blank ? "" : r[1], colW);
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

            doc.close();
            return out.toByteArray();
        } catch (Exception e2) {
            throw new ApiException("Failed to generate employee profile");
        }
    }
}
