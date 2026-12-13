package com.hirehearsal.assessment;

import java.util.List;

/** Typed view of {@code shared/mcq-bank.json}, the multiple-choice bank shared with the web app. */
public final class McqBankModel {

    private McqBankModel() {
    }

    public record BankFile(int version, String note, List<Section> sections) {
    }

    public record Section(String id, String label, String blurb, List<Question> questions) {
    }

    public record Question(
            String id,
            String topic,
            String difficulty,
            String prompt,
            List<String> options,
            int answer,
            String explanation) {
    }
}
