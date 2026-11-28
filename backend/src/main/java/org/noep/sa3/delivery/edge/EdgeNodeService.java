package org.noep.sa3.delivery.edge;

import lombok.RequiredArgsConstructor;
import org.noep.common.audit.AuditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The centre edge servers and their (simulated) internet link to the national server. */
@Service
@RequiredArgsConstructor
public class EdgeNodeService {

    private final EdgeNodeRepository nodes;
    private final AuditService audit;

    @Transactional
    public EdgeNode node(String centreCode, String city) {
        return nodes.findById(centreCode).orElseGet(() -> {
            EdgeNode n = new EdgeNode();
            n.setCentreCode(centreCode);
            n.setCity(city);
            n.setCloudLinkUp(true);
            return nodes.save(n);
        });
    }

    public boolean linkUp(String centreCode) {
        return nodes.findById(centreCode).map(EdgeNode::isCloudLinkUp).orElse(true);
    }

    @Transactional
    public EdgeNode setLink(String centreCode, String city, boolean up) {
        EdgeNode n = node(centreCode, city);
        n.setCloudLinkUp(up);
        if (!up) n.setLastSyncError("Internet link down (simulated)");
        audit.record(up ? "CBT_LINK_RESTORED" : "CBT_LINK_DOWN", "EDGE_NODE", centreCode, "simulated");
        return nodes.save(n);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordSync(String centreCode, String error) {
        nodes.findById(centreCode).ifPresent(n -> {
            if (error == null) n.setLastSyncAt(java.time.Instant.now());
            n.setLastSyncError(error == null ? null : error.substring(0, Math.min(300, error.length())));
        });
    }
}
