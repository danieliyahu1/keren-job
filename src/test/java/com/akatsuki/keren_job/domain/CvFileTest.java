package com.akatsuki.keren_job.domain;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CvFileTest {

    @Test
    @DisplayName("equality and hashing compare the byte content, not the array reference")
    void equalityUsesContent() {
        CvFile first = new CvFile("cv.docx", new byte[]{1, 2});
        CvFile same = new CvFile("cv.docx", new byte[]{1, 2});
        CvFile differentBytes = new CvFile("cv.docx", new byte[]{1, 3});
        CvFile differentName = new CvFile("other.docx", new byte[]{1, 2});

        assertThat(first).isEqualTo(same).hasSameHashCodeAs(same);
        assertThat(first).isNotEqualTo(differentBytes).isNotEqualTo(differentName).isNotEqualTo(null);
        assertThat(first.equals("not a file")).isFalse();
        assertThat(new CvFile(null, new byte[0])).isEqualTo(new CvFile(null, new byte[0]));
    }

    @Test
    @DisplayName("toString names the file and its size without dumping the content")
    void toStringNamesFileAndSize() {
        assertThat(new CvFile("cv.docx", new byte[3])).hasToString("CvFile[filename=cv.docx, bytes=3]");
    }
}
