package org.noep.sa1.allocation;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.lowagie.text.*;
import com.lowagie.text.pdf.PdfPCell;
import com.lowagie.text.pdf.PdfPTable;
import com.lowagie.text.pdf.PdfWriter;
import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.noep.common.error.ApiException;
import org.noep.common.util.Hashing;
import org.noep.common.util.Refs;
import org.noep.sa1.application.ExamApplication;
import org.noep.sa1.application.ExamApplicationRepository;
import org.noep.sa1.candidate.CandidateProfile;
import org.noep.sa1.candidate.CandidateRepository;
import org.noep.sa1.centre.CentreLab;
import org.noep.sa1.centre.CentreLabRepository;
import org.noep.sa1.centre.ExamCentre;
import org.noep.sa1.centre.ExamCentreRepository;
import org.noep.sa1.examconfig.ExamConfigService;
import org.noep.sa1.examconfig.ExamShift;
import org.noep.sa1.examconfig.Examination;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Admit cards: one VALID card per application. The QR code carries only a random token id and its HMAC
 * signature (no personal data); verification re-checks the signature, the card status and the allocation.
 * PDFs are rendered on download, outside any allocation lock.
 */
@Service
@RequiredArgsConstructor
public class AdmitCardService {

    public static final int REPORTING_MINUTES_BEFORE = 60;
    static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a").withZone(IST);

    private final AdmitCardRepository cards;
    private final CentreAllocationRepository allocations;
    private final ExamCentreRepository centres;
    private final CentreLabRepository labs;
    private final CandidateRepository candidates;
    private final ExamApplicationRepository applications;
    private final ExamConfigService exams;
    private final AuditService audit;

    @Value("${noep.admit-card.secret:dev-only-admit-card-secret}")
    private String secret;
    @Value("${noep.public-base-url:http://localhost:8080}")
    private String publicBaseUrl;

    public record Verification(boolean valid, String status, String message, String cardNo, String candidate, String examName,
                               String centre, String city, String shift, String reporting, String seat) {}

    /** Everything printed on a card (also used for the candidate dashboard). */
    public record CardDetails(String cardNo, String status, String candidateName, String neid, String examCode, String examName,
                              String applicationNumber, String centreName, String centreCode, String address, String city,
                              String labCode, String seat, String shiftCode, String shiftStage, Instant startsAt, Instant endsAt,
                              Instant reportingAt, Instant issuedAt) {}

    AdmitCard issue(CentreAllocation a) {
        AdmitCard c = new AdmitCard();
        c.setCardNo(Refs.prefixed("ADM", 10));
        c.setAllocationId(a.getId());
        c.setApplicationId(a.getApplicationId());
        c.setCandidateId(a.getCandidateId());
        c.setStatus("VALID");
        c.setActiveKey(String.valueOf(a.getApplicationId()));
        c.setTokenId(Refs.prefixed("T", 16));
        c.setIssuedAt(Instant.now());
        c = cards.save(c);
        audit.record("ADMIT_CARD_ISSUED", "ADMIT_CARD", c.getCardNo(), "allocation=" + a.getAllocationRef());
        return c;
    }

    /** Marks the current valid card of an application REPLACED or REVOKED (its QR code stops verifying). */
    void retire(Long applicationId, String status, String reason) {
        cards.findByActiveKey(String.valueOf(applicationId)).ifPresent(c -> {
            c.setStatus(status);
            c.setActiveKey(null);
            c.setRevokedAt(Instant.now());
            c.setRevokeReason(reason);
            cards.saveAndFlush(c);
            audit.record("ADMIT_CARD_" + status, "ADMIT_CARD", c.getCardNo(), reason);
        });
    }

    public String token(AdmitCard c) {
        return c.getTokenId() + "." + sign(c.getTokenId());
    }

    /** The card a QR token belongs to, if its signature is genuine (any status). */
    @Transactional(readOnly = true)
    public java.util.Optional<AdmitCard> cardForToken(String token) {
        if (token == null || !token.contains(".")) return java.util.Optional.empty();
        String id = token.substring(0, token.indexOf('.'));
        if (!Hashing.constantTimeEquals(sign(id), token.substring(token.indexOf('.') + 1))) return java.util.Optional.empty();
        return cards.findByTokenId(id);
    }

    @Transactional(readOnly = true)
    public Verification verify(String token) {
        if (token == null || !token.contains(".")) return invalid("MALFORMED", "This is not an NOEP admit-card code");
        String id = token.substring(0, token.indexOf('.'));
        String sig = token.substring(token.indexOf('.') + 1);
        if (!Hashing.constantTimeEquals(sign(id), sig)) {
            audit.recordAs("ANONYMOUS", null, "ADMIT_CARD_VERIFY_FAILED", "ADMIT_CARD", null, "reason=bad signature");
            return invalid("TAMPERED", "The code's signature is not valid – the admit card may be forged");
        }
        AdmitCard c = cards.findByTokenId(id).orElse(null);
        if (c == null) return invalid("UNKNOWN", "No admit card exists for this code");
        CardDetails d = details(c);
        boolean allocationActive = allocations.findById(c.getAllocationId()).map(a -> "ACTIVE".equals(a.getStatus())).orElse(false);
        boolean ok = "VALID".equals(c.getStatus()) && allocationActive;
        String msg = ok ? "Valid admit card" : "REPLACED".equals(c.getStatus()) ? "This admit card was replaced by a newer one"
                : "REVOKED".equals(c.getStatus()) ? "This admit card was revoked" : "The allocation is no longer active";
        audit.recordAs("ANONYMOUS", null, "ADMIT_CARD_VERIFIED", "ADMIT_CARD", c.getCardNo(), "valid=" + ok);
        return new Verification(ok, c.getStatus(), msg, c.getCardNo(), mask(d.candidateName()), d.examName(), d.centreName(), d.city(),
                d.shiftCode() + " · " + WHEN.format(d.startsAt()), WHEN.format(d.reportingAt()), d.seat());
    }

    @Transactional(readOnly = true)
    public CardDetails details(AdmitCard c) {
        CentreAllocation a = allocations.findById(c.getAllocationId()).orElseThrow();
        ExamCentre centre = centres.findById(a.getCentreId()).orElseThrow();
        CentreLab lab = labs.findById(a.getLabId()).orElseThrow();
        CandidateProfile cand = candidates.findById(a.getCandidateId()).orElseThrow();
        ExamApplication app = applications.findById(a.getApplicationId()).orElseThrow();
        Examination exam = exams.requireExam(a.getExamId());
        ExamShift shift = exam.getShifts().stream().filter(s -> s.getId().equals(a.getShiftId())).findFirst().orElseThrow();
        Instant end = shift.getStartsAt().plusSeconds(shift.getDurationMinutes() * 60L);
        return new CardDetails(c.getCardNo(), c.getStatus(), cand.getFullName(), cand.getNeid(), exam.getCode(), exam.getName(),
                app.getApplicationNumber(), centre.getName(), centre.getCentreCode(), centre.getAddress() + ", " + centre.getCity() + ", "
                + centre.getState() + " " + centre.getPinCode(), centre.getCity(), lab.getLabCode(), seatLabel(lab.getLabCode(), a.getSeatNo()),
                shift.getCode(), shift.getStage(), shift.getStartsAt(), end, shift.getStartsAt().minusSeconds(REPORTING_MINUTES_BEFORE * 60L),
                c.getIssuedAt());
    }

    /** Candidate download: only their own, currently valid card. */
    @Transactional(readOnly = true)
    public byte[] pdfForCandidate(Long candidateId, String cardNo) {
        AdmitCard c = cards.findByCardNo(cardNo).filter(x -> x.getCandidateId().equals(candidateId))
                .orElseThrow(() -> ApiException.notFound("Admit card"));
        if (!"VALID".equals(c.getStatus())) throw ApiException.conflict("CARD_NOT_VALID", "This admit card is " + c.getStatus() + "; download the current one");
        return pdf(c);
    }

    @Transactional(readOnly = true)
    public byte[] pdfForAdmin(String cardNo) {
        return pdf(cards.findByCardNo(cardNo).orElseThrow(() -> ApiException.notFound("Admit card")));
    }

    byte[] pdf(AdmitCard c) {
        CardDetails d = details(c);
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Document doc = new Document(PageSize.A4, 40, 40, 40, 40);
            PdfWriter.getInstance(doc, out);
            doc.open();
            Font title = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 16), h = FontFactory.getFont(FontFactory.HELVETICA_BOLD, 10),
                    n = FontFactory.getFont(FontFactory.HELVETICA, 10), small = FontFactory.getFont(FontFactory.HELVETICA, 8);
            doc.add(new Paragraph("National Online Examination Platform", title));
            doc.add(new Paragraph("ADMIT CARD – " + d.examName(), h));
            doc.add(new Paragraph("Admit card no. " + d.cardNo() + (("VALID".equals(d.status())) ? "" : "   [" + d.status() + " – NOT VALID]"), n));
            doc.add(Chunk.NEWLINE);
            PdfPTable t = new PdfPTable(new float[]{3, 5, 3});
            t.setWidthPercentage(100);
            String[][] rows = {{"Candidate", d.candidateName()}, {"NEID", d.neid()}, {"Application no.", String.valueOf(d.applicationNumber())},
                    {"Examination", d.examCode() + " – " + d.examName()}, {"Shift", d.shiftCode() + " (" + d.shiftStage() + ")"},
                    {"Date and time", WHEN.format(d.startsAt()) + " – " + DateTimeFormatter.ofPattern("h:mm a").withZone(IST).format(d.endsAt())},
                    {"Reporting time", WHEN.format(d.reportingAt())}, {"Centre", d.centreName() + " (" + d.centreCode() + ")"},
                    {"Address", d.address()}, {"Seat", d.seat() + " (lab " + d.labCode() + ")"}};
            PdfPCell qr = new PdfPCell(Image.getInstance(qrPng(publicBaseUrl + "/verify-admit-card?token=" + token(c))), true);
            qr.setRowspan(rows.length);
            qr.setPadding(6);
            for (int i = 0; i < rows.length; i++) {
                t.addCell(new PdfPCell(new Phrase(rows[i][0], h)));
                t.addCell(new PdfPCell(new Phrase(rows[i][1], n)));
                if (i == 0) t.addCell(qr);
            }
            doc.add(t);
            doc.add(Chunk.NEWLINE);
            doc.add(new Paragraph("Instructions", h));
            for (String s : new String[]{"Report at the centre by the reporting time; entry closes when the shift starts.",
                    "Carry this admit card and an original photo identity document.",
                    "Electronic devices, calculators and study material are not allowed inside the lab.",
                    "The QR code is checked at entry; only the latest admit card is valid."}) {
                doc.add(new Paragraph("• " + s, n));
            }
            doc.add(Chunk.NEWLINE);
            doc.add(new Paragraph("Issued " + WHEN.format(d.issuedAt()) + ". Verify at " + publicBaseUrl + "/verify-admit-card", small));
            doc.close();
            return out.toByteArray();
        } catch (Exception e) {
            throw new IllegalStateException("Admit card could not be rendered", e);
        }
    }

    static byte[] qrPng(String content) throws Exception {
        BitMatrix m = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 220, 220, Map.of(EncodeHintType.MARGIN, 1));
        try (ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            MatrixToImageWriter.writeToStream(m, "PNG", out);
            return out.toByteArray();
        }
    }

    public static String seatLabel(String labCode, int seatNo) {
        return labCode + "-" + String.format("%03d", seatNo);
    }

    private String sign(String tokenId) {
        return Hashing.hmacSha256Hex(secret, "noep-admit-card|" + tokenId).substring(0, 32);
    }

    private static String mask(String name) {
        return Arrays.stream(name.split(" ")).map(p -> p.isEmpty() ? p : p.charAt(0) + "*".repeat(Math.max(1, p.length() - 1)))
                .collect(Collectors.joining(" "));
    }

    private static Verification invalid(String status, String message) {
        return new Verification(false, status, message, null, null, null, null, null, null, null, null);
    }
}
