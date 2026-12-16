package com.blockandsole.shared.csv;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.blockandsole.shared.csv.Csv.CsvFormatException;
import com.blockandsole.shared.csv.Csv.Row;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

class CsvTest {

    @Test
    void readsQuotesCommasNewlinesAndBom() {
        List<Row> rows = Csv.parse("﻿a,b,c\r\n\"x, y\",\"say \"\"hi\"\"\",\"two\nlines\"\n\n1,,3");
        assertThat(rows).hasSize(3);
        assertThat(rows.get(0).cells()).containsExactly("a", "b", "c");
        assertThat(rows.get(1).cells()).containsExactly("x, y", "say \"hi\"", "two\nlines");
        assertThat(rows.get(2).line()).isEqualTo(5);
        assertThat(rows.get(2).cells()).containsExactly("1", "", "3");
    }

    @Test
    void refusesBrokenQuotes() {
        assertThatThrownBy(() -> Csv.parse("a,\"open\nb")).isInstanceOf(CsvFormatException.class);
        assertThatThrownBy(() -> Csv.parse("a,b\"c\"")).isInstanceOf(CsvFormatException.class);
    }

    @Test
    void guardsFormulasAndRoundTrips() {
        StringBuilder out = new StringBuilder();
        Csv.writeRow(out, Arrays.asList("=SUM(A1)", "+1", "-x", "@cmd", "plain, text", null, "quote\"d"));
        assertThat(out.toString()).isEqualTo("'=SUM(A1),'+1,'-x,'@cmd,\"plain, text\",,\"quote\"\"d\"\r\n");
        List<String> back = Csv.parse(out.toString()).get(0).cells().stream().map(Csv::unguard).toList();
        assertThat(back).containsExactly("=SUM(A1)", "+1", "-x", "@cmd", "plain, text", "", "quote\"d");
    }
}
