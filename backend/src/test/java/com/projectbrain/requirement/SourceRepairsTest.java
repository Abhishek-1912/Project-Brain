package com.projectbrain.requirement;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;

import com.projectbrain.requirement.RequirementInventoryService.ItemView;
import com.projectbrain.requirement.SourceCheck.Line;
import com.projectbrain.requirement.SourceRepairs.Kind;
import com.projectbrain.requirement.SourceRepairs.Repair;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** A made-up document that says things twice: in detail, then in a timeline and a list of deliverables. */
class SourceRepairsTest {

	private static final String DETAIL = "Bakery site > Ordering";

	private static final String TIMELINE = "Bakery site > Plan > 2-week timeline";

	private static final NavigableMap<Integer, Line> LINES = lines(
			line(1, DETAIL, "The service offers CRUD for four product types."),
			line(2, DETAIL, "| Breads | GET /api/breads |"),
			line(3, DETAIL, "- Image upload endpoint stores product photos"),
			line(4, DETAIL, "- Order inbox: list and delete orders"),
			line(5, TIMELINE, "| 4 | Backend | Image upload endpoint |"),
			line(6, TIMELINE, "| 5 | Owner | Newsletter signup |"),
			line(7, "Bakery site > Final deliverables", "| admin | Order inbox, photo library |"));

	@Test
	void aSummaryThatRepeatsADetailIsOfferedAsADuplicate() {
		List<Repair> repairs = SourceRepairs.propose(List.of(item(1, "Image upload endpoint", 3),
				item(2, "Implement image upload endpoint", 5), item(3, "Newsletter signup", 6),
				item(4, "Order inbox", 4), item(5, "Admin order inbox", 7)), LINES);

		assertThat(repairs).extracting(repair -> repair.item().code(), Repair::kind, Repair::supersededBy)
			.containsExactly(
					org.assertj.core.groups.Tuple.tuple("REQ-002", Kind.MARK_DUPLICATE, List.of("REQ-001")),
					org.assertj.core.groups.Tuple.tuple("REQ-005", Kind.MARK_DUPLICATE, List.of("REQ-004")));
	}

	@Test
	void numberedPlaceholdersFromOneLineAreQuestionedButNumberedNamesAreNot() {
		List<Repair> repairs = SourceRepairs.propose(List.of(item(1, "CRUD for product type 1", 1),
				item(2, "CRUD for product type 2", 1), item(3, "CRUD for product type 3", 1),
				item(4, "Breads endpoint", 2)), LINES);

		assertThat(repairs).extracting(repair -> repair.item().code()).containsExactly("REQ-001", "REQ-002", "REQ-003");
		assertThat(repairs).allMatch(repair -> repair.kind() == Kind.DISMISS_PLACEHOLDER);
		assertThat(SourceRepairs.propose(List.of(item(1, "CRUD for product type 1", 1)), LINES)).isEmpty();
	}

	private static ItemView item(int number, String title, int ref) {
		var refs = JsonMapper.builder().build().createArrayNode().add(ref);
		return new ItemView(UUID.randomUUID(), UUID.randomUUID(), "REQ-00" + number, title, title, "API", "Api", "HIGH", "",
				LINES.get(ref).text(), refs, "EXTRACTED", null, false, OffsetDateTime.now(), 0, false, false,
				JsonMapper.builder().build().createArrayNode(), false, false, List.of(), null);
	}

	private static NavigableMap<Integer, Line> lines(Line... all) {
		NavigableMap<Integer, Line> lines = new TreeMap<>();
		Arrays.stream(all).forEach(line -> lines.put(line.number(), line));
		return lines;
	}

	private static Line line(int number, String section, String text) {
		return new Line(number, text, "TEXT", true, section);
	}

}
