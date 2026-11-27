package org.noep.sa4.gateway.mock.server;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.noep.common.util.Hashing;
import org.noep.sa4.gateway.mock.ConditionalOnMockProviders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.TreeSet;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Synthetic people known to the simulated UIDAI and DigiLocker systems (src/main/resources/mock).
 * Shared only between the mock "external" servers – never used by SA1 directly.
 */
@Component
@ConditionalOnMockProviders
public class SyntheticIdentityRegistry {

    public record Doc(String docType, String issuer, String qualification, Integer passingYear,
                      BigDecimal percentage, LocalDate issueDate, boolean verified) {}

    public record Persona(String identityNumber, String uidToken, String digiLockerId, String name, LocalDate dateOfBirth,
                          String gender, String mobile, String scenario, String uidaiBehaviour, List<Doc> documents) {
        public String maskedIdentityRef() {
            return "XXXX-XXXX-" + identityNumber.substring(identityNumber.length() - 4);
        }
    }

    /** Range of hand-written personas; unknown numbers inside it are reported as "not found". */
    static final String RESERVED_PREFIX = "99990000";
    private static final java.util.regex.Pattern SAMPLE_NUMBER = java.util.regex.Pattern.compile("9999\\d{8}");

    private final Map<String, Persona> byNumber = new LinkedHashMap<>();
    private final Map<String, Persona> byToken = new ConcurrentHashMap<>();
    private final Map<String, Persona> byDigiLockerId = new ConcurrentHashMap<>();
    private final Map<String, Persona> generated = new ConcurrentHashMap<>();
    /**
     * The simulated UIDAI/DigiLocker "own database" of generated people: only their (synthetic) numbers are kept,
     * because each person is regenerated deterministically from the number. Without it, a candidate registered
     * with a generated number could no longer be found by DigiLocker after a restart.
     */
    private final Path storeFile;
    private final ObjectMapper mapper;

    public SyntheticIdentityRegistry(ObjectMapper mapper,
                                     @Value("${noep.mock.identity-store:./data/mock-provider-identities.json}") String storeFile) throws IOException {
        this.mapper = mapper;
        this.storeFile = storeFile == null || storeFile.isBlank() ? null : Path.of(storeFile);
        try (InputStream in = new ClassPathResource("mock/synthetic-identities.json").getInputStream()) {
            JsonNode root = mapper.readTree(in);
            for (JsonNode p : root.get("personas")) {
                List<Doc> docs = new ArrayList<>();
                for (JsonNode d : p.get("documents")) {
                    docs.add(new Doc(d.get("docType").asText(), d.get("issuer").asText(), d.get("qualification").asText(),
                            d.hasNonNull("passingYear") ? d.get("passingYear").asInt() : null,
                            d.hasNonNull("percentage") ? d.get("percentage").decimalValue() : null,
                            LocalDate.parse(d.get("issueDate").asText()), d.get("verified").asBoolean()));
                }
                String number = p.get("identityNumber").asText();
                String token = uidTokenFor(number);
                Persona persona = new Persona(number, token, "DL-" + token.substring(0, 12).toUpperCase(),
                        p.get("name").asText(), LocalDate.parse(p.get("dateOfBirth").asText()), p.get("gender").asText(),
                        p.get("mobile").asText(), p.path("scenario").asText(""),
                        p.hasNonNull("uidaiBehaviour") ? p.get("uidaiBehaviour").asText() : null, docs);
                byNumber.put(number, persona);
                byToken.put(token, persona);
                byDigiLockerId.put(persona.digiLockerId(), persona);
            }
        }
        if (this.storeFile != null && Files.exists(this.storeFile)) {
            for (JsonNode n : mapper.readTree(this.storeFile.toFile()).path("generatedIdentityNumbers")) {
                String number = n.asText();
                if (SAMPLE_NUMBER.matcher(number).matches() && !byNumber.containsKey(number)) {
                    generated.computeIfAbsent(number, this::generate);
                }
            }
        }
    }

    private synchronized void persist() {
        if (storeFile == null) return;
        try {
            if (storeFile.getParent() != null) Files.createDirectories(storeFile.getParent());
            Path tmp = storeFile.resolveSibling(storeFile.getFileName() + ".tmp");
            mapper.writerWithDefaultPrettyPrinter().writeValue(tmp.toFile(),
                    Map.of("_comment", "Simulated UIDAI/DigiLocker records of generated sample people (synthetic numbers only)",
                            "generatedIdentityNumbers", new TreeSet<>(generated.keySet())));
            Files.move(tmp, storeFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException("Could not save the simulated identity store", e);
        }
    }

    /** Simulates UIDAI's UID token: stable per person, not reversible to the number. */
    public static String uidTokenFor(String identityNumber) {
        return Hashing.sha256Hex("mock-uidai-uid-token|" + identityNumber).substring(0, 40);
    }

    public Optional<Persona> byIdentityNumber(String number) {
        Persona p = byNumber.get(number);
        if (p != null) return Optional.of(p);
        if (number == null || !SAMPLE_NUMBER.matcher(number).matches() || number.startsWith(RESERVED_PREFIX)) {
            return Optional.empty();
        }
        Persona existing = generated.get(number);
        if (existing != null) return Optional.of(existing);
        Persona created = generated.computeIfAbsent(number, this::generate);
        persist();
        return Optional.of(created);
    }

    private static final String[] MALE = {"Aditya", "Rahul", "Karan", "Vivek", "Siddharth", "Nikhil", "Harsh", "Manish"};
    private static final String[] FEMALE = {"Neha", "Pooja", "Ishita", "Riya", "Shreya", "Anjali", "Divya", "Tanvi"};
    private static final String[] SURNAME = {"Gupta", "Singh", "Kumar", "Joshi", "Mishra", "Pillai", "Bose", "Kulkarni", "Chauhan", "Menon"};
    private static final String[][] DEGREE = {
            {"Bachelor of Science", "University of Delhi"}, {"Bachelor of Arts", "University of Mumbai"},
            {"Bachelor of Commerce", "University of Calcutta"}, {"Bachelor of Technology", "Anna University"}};

    /**
     * Any other 12-digit number starting 9999 resolves to a stable, generated graduate (the same number always
     * yields the same person), so new registrations are not limited to the hand-written personas.
     */
    private Persona generate(String number) {
        java.util.Random r = new java.util.Random(Hashing.sha256Hex("sample-person|" + number).hashCode());
        boolean female = r.nextBoolean();
        String first = female ? FEMALE[r.nextInt(FEMALE.length)] : MALE[r.nextInt(MALE.length)];
        String name = first + " " + SURNAME[r.nextInt(SURNAME.length)];
        int birthYear = 1999 + r.nextInt(6); // 20–27 years old: within the SSC / Bank PO age limits
        LocalDate dob = LocalDate.of(birthYear, 1 + r.nextInt(12), 1 + r.nextInt(28));
        String[] degree = DEGREE[r.nextInt(DEGREE.length)];
        int y10 = birthYear + 16, y12 = birthYear + 18, yGrad = birthYear + 21;
        List<Doc> docs = List.of(
                new Doc("CLASS_10_MARKSHEET", "Central Board of Secondary Education", "Secondary School Examination (Class X)",
                        y10, pct(r), LocalDate.of(y10, 5, 25), true),
                new Doc("CLASS_12_MARKSHEET", "Central Board of Secondary Education", "Senior School Certificate Examination (Class XII)",
                        y12, pct(r), LocalDate.of(y12, 5, 25), true),
                new Doc("GRADUATION_MARKSHEET", degree[1], degree[0], yGrad, pct(r), LocalDate.of(yGrad, 9, 15), true));
        String token = uidTokenFor(number);
        Persona p = new Persona(number, token, "DL-" + token.substring(0, 12).toUpperCase(), name, dob,
                female ? "F" : "M", "9" + number.substring(3), "Graduate (generated sample person)", null, docs);
        byToken.put(token, p);
        byDigiLockerId.put(p.digiLockerId(), p);
        return p;
    }

    private static BigDecimal pct(java.util.Random r) {
        return BigDecimal.valueOf(6500 + r.nextInt(2500), 2); // 65.00 – 89.99
    }

    public Optional<Persona> byUidToken(String token) {
        return Optional.ofNullable(byToken.get(token));
    }

    public Optional<Persona> byDigiLockerId(String id) {
        return Optional.ofNullable(byDigiLockerId.get(id));
    }

    /** Resolves a DigiLocker login hint (UID token or DigiLocker id). */
    public Optional<Persona> byLoginHint(String hint) {
        return byUidToken(hint).or(() -> byDigiLockerId(hint));
    }

    public Collection<Persona> all() {
        return byNumber.values();
    }
}
