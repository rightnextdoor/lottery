package com.lotteryapp.lottery.ingestion.reader;

import com.lotteryapp.lottery.domain.source.SourceType;
import java.util.List;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class PdfDocumentReader implements DocumentReader {
    @Value("${lottery.ingestion.maxPdfPages:300}") private int maxPages;
    public SourceType type() { return SourceType.PDF; }
    public SourceDocument read(byte[] bytes) throws Exception {
        try (PDDocument pdf = PDDocument.load(bytes)) {
            PDFTextStripper stripper = new PDFTextStripper();
            stripper.setSortByPosition(true);
            stripper.setEndPage(Math.max(1, maxPages));
            return new SourceDocument(type(), stripper.getText(pdf), null, null, List.of(), pdf.getNumberOfPages() > maxPages);
        }
    }
}
