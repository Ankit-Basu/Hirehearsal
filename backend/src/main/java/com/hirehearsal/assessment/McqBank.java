package com.hirehearsal.assessment;

import com.hirehearsal.assessment.McqBankModel.BankFile;
import com.hirehearsal.assessment.McqBankModel.Question;
import com.hirehearsal.assessment.McqBankModel.Section;
import com.hirehearsal.web.ApiException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

/**
 * The multiple-choice bank behind mock tests. Same file as the web app's offline engine, so a test taken
 * with the API down asks exactly the same questions.
 */
@Component
public class McqBank {

    static final String RESOURCE = "bank/mcq-bank.json";

    private final BankFile model;

    public McqBank(ObjectMapper mapper) {
        try (InputStream in = new ClassPathResource(RESOURCE).getInputStream()) {
            this.model = mapper.readValue(in, BankFile.class);
        } catch (IOException ex) {
            throw new IllegalStateException("Could not load the MCQ bank from " + RESOURCE, ex);
        }
    }

    /** Loads the bank without a Spring context, for unit tests. */
    public static McqBank load() {
        return new McqBank(JsonMapper.shared());
    }

    public List<Section> sections() {
        return model.sections();
    }

    public Optional<Section> section(String id) {
        return model.sections().stream().filter(section -> section.id().equalsIgnoreCase(id)).findFirst();
    }

    public String labelOf(String sectionId) {
        return section(sectionId).map(Section::label).orElse(sectionId);
    }

    /** Every section id, used when the candidate does not narrow the test down. */
    public List<String> allSectionIds() {
        return model.sections().stream().map(Section::id).toList();
    }

    public int available(List<String> sectionIds) {
        return sectionIds.stream().mapToInt(id -> resolve(id).questions().size()).sum();
    }

    /**
     * Draws {@code count} questions spread evenly over the chosen sections, then groups them section by
     * section the way a real placement test is laid out. A section that runs dry leaves its slots to the
     * others rather than repeating a question.
     */
    public List<Picked> pick(List<String> sectionIds, int count, Random random) {
        Map<String, Deque<Question>> pools = new LinkedHashMap<>();
        for (String sectionId : sectionIds) {
            Section section = resolve(sectionId);
            List<Question> questions = new ArrayList<>(section.questions());
            Collections.shuffle(questions, random);
            pools.put(section.id(), new ArrayDeque<>(questions));
        }

        List<Picked> picked = new ArrayList<>();
        while (picked.size() < count) {
            boolean tookOne = false;
            for (Map.Entry<String, Deque<Question>> entry : pools.entrySet()) {
                if (picked.size() == count) {
                    break;
                }
                Question question = entry.getValue().poll();
                if (question != null) {
                    picked.add(new Picked(entry.getKey(), question));
                    tookOne = true;
                }
            }
            if (!tookOne) {
                break; // the bank ran out before the requested count
            }
        }

        List<String> order = List.copyOf(pools.keySet());
        picked.sort(Comparator.comparingInt(item -> order.indexOf(item.sectionId())));
        return picked;
    }

    private Section resolve(String sectionId) {
        return section(sectionId)
                .orElseThrow(() -> ApiException.badRequest("'" + sectionId + "' is not a section of the test bank."));
    }

    /** A bank question together with the section it came from. */
    public record Picked(String sectionId, Question question) {
    }
}
