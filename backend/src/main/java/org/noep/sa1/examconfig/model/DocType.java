package org.noep.sa1.examconfig.model;

public enum DocType {
    CLASS_10_MARKSHEET("Class 10 marksheet"),
    CLASS_12_MARKSHEET("Class 12 marksheet"),
    GRADUATION_MARKSHEET("Graduation marksheet / degree"),
    POST_GRADUATION_MARKSHEET("Post-graduation marksheet / degree"),
    CATEGORY_CERTIFICATE("Category (caste/EWS) certificate"),
    PWD_CERTIFICATE("Disability (PwD/UDID) certificate");

    private final String label;

    DocType(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }

    public static boolean isKnown(String value) {
        for (DocType t : values()) {
            if (t.name().equals(value)) {
                return true;
            }
        }
        return false;
    }
}
