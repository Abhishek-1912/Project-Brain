package com.projectbrain.portal;

import java.util.List;
import java.util.UUID;

import com.projectbrain.portal.PortalViews.PortalProject;
import com.projectbrain.portal.PortalViews.PortalProjectDetail;
import com.projectbrain.shared.web.NotFoundException;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What a client contact sees. Every route runs inside PortalTx and answers 404 for anything they cannot see. */
@RestController
@RequestMapping("/api/v1/portal/clients/{clientId}")
class PortalController {

	private final PortalTx portalTx;

	private final PortalReadStore reads;

	PortalController(PortalTx portalTx, PortalReadStore reads) {
		this.portalTx = portalTx;
		this.reads = reads;
	}

	@GetMapping("/projects")
	List<PortalProject> projects(@PathVariable UUID clientId) {
		return portalTx.inClient(clientId, reads::portalProjects);
	}

	@GetMapping("/projects/{projectId}")
	PortalProjectDetail project(@PathVariable UUID clientId, @PathVariable UUID projectId) {
		return portalTx.inClient(clientId, () -> {
			PortalProject project = reads.portalProjects()
				.stream()
				.filter(p -> p.projectId().equals(projectId))
				.findFirst()
				.orElseThrow(() -> new NotFoundException("Not found."));
			return new PortalProjectDetail(project, reads.scopeVersions(projectId),
					reads.releaseAcceptances(projectId));
		});
	}

}
