package agent;

//Template za klasifikaciju namere korisnika - implementira ga AIModel
//made by: @seemovitch

public interface IntentClassifier {

    Intent classify(String userRequest);

    enum Intent {
        EXTRACT_INFORMATION,
        FILL_FORM,
        MERGE_DOCUMENTS,
        AGGREGATE_QUERY
    }
}
