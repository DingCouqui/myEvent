package dev.myevent.domain;

import dev.myevent.domain.basic.Source;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/** An immutable editor input. GUI selections generate ordinary, editable v1 source. */
public record EditorConfig(String name, String description, Run.Rules rules, Source source) {
    public EditorConfig {
        name = Draft.validateName(name);
        if (description.length() > 512 || description.indexOf('§') >= 0
                || description.codePoints().anyMatch(Character::isISOControl)) throw new IllegalArgumentException();
    }

    public static Source generate(Goal goal) {
        String condition = switch (goal) {
            case Goal.Timer timer -> "ON LEAVE " + timer.from() + ":START TIMER:END ON:ON ENTER "
                    + timer.to() + ":STOP TIMER:COMPLETE:END ON:RANK BY TIMER ASC";
            case Goal.None ignored -> "";
            case Goal.Count c -> "COUNT(V)>=" + c.minimum();
            case Goal.Pattern pattern -> Arrays.stream(PositionGroups.encode(pattern).split("[+]"))
                    .map(group -> "ALL(V,SLOTS(" + group + "))").collect(Collectors.joining(" OR "));
        };
        if (goal instanceof Goal.Timer) return Source.line("PROGRAM Activity:" + condition + ":END");
        return Source.line("PROGRAM Activity:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V:"
                + (condition.isEmpty() ? "" : "IF " + condition + " THEN:COMPLETE:END IF:") + "END ON:END");
    }

    public Goal.Match simulate(Set<Integer> slots) {
        if (slots.stream().anyMatch(slot -> slot < 1 || slot > rules.layout().size())) throw new IllegalArgumentException();
        return rules.plan().evaluate(slots);
    }
}
