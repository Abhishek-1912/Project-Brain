package com.projectbrain.requirement;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class DocumentChangesTest {

	@Test
	void restyledAndMovedLinesAreNotChanges() {
		var lines = DocumentChanges.between("# Plan\n- Admin login\n- Blog", "Blog\n# Plan\n1. Admin  login\n- Contact form");

		assertThat(lines.added()).containsExactly("- Contact form");
		assertThat(lines.removed()).isEmpty();
	}

	@Test
	void requirementsAndQuestionsAboutChangedLinesAreFound() {
		var lines = DocumentChanges.between("- Store images in Cloudinary", "- Store images on disk");

		assertThat(DocumentChanges.touches("Store images in Cloudinary", lines.removed())).isTrue();
		assertThat(DocumentChanges.concerns("Where are uploaded images stored? Cloudinary?", lines)).isTrue();
		assertThat(DocumentChanges.concerns("Which email service sends messages?", lines)).isFalse();
	}

}
