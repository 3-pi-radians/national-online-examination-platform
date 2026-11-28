package org.noep.sa3.delivery.edge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.noep.sa3.delivery.security.EdgeCrypto;
import org.springframework.stereotype.Component;

/** Answers are stored encrypted at the edge; the associated data binds each value to its session and question. */
@Component
@RequiredArgsConstructor
public class AnswerCodec {
    private final EdgeCrypto crypto;
    private final ObjectMapper json;

    public String seal(ExamSession x, String questionKey, JsonNode answer) {
        if (answer == null || answer.isNull()) return null;
        return crypto.sealText("answers", answer.toString(), aad(x, questionKey));
    }

    public JsonNode open(ExamSession x, String questionKey, String sealed) {
        if (sealed == null) return null;
        try {
            return json.readTree(crypto.openText("answers", sealed, aad(x, questionKey)));
        } catch (java.io.IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String aad(ExamSession x, String questionKey) {
        return "answer|" + x.getSessionRef() + "|" + questionKey;
    }
}
