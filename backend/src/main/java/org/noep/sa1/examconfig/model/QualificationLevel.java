package org.noep.sa1.examconfig.model;

/** Ordered education levels and the DigiLocker document that proves each one. */
public enum QualificationLevel {
    CLASS_10(DocType.CLASS_10_MARKSHEET),
    CLASS_12(DocType.CLASS_12_MARKSHEET),
    GRADUATION(DocType.GRADUATION_MARKSHEET),
    POST_GRADUATION(DocType.POST_GRADUATION_MARKSHEET);

    private final DocType proof;

    QualificationLevel(DocType proof) {
        this.proof = proof;
    }

    public DocType proof() {
        return proof;
    }

    public boolean atLeast(QualificationLevel other) {
        return ordinal() >= other.ordinal();
    }
}
