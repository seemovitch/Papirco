package model;

//Sadrzaj i struktuiranje podataka
//made by: @seemovitch

import java.util.List;

public class DocumentData {

    private List<TableData> tables;
    private String text;

    public List<TableData> getTables() {
        return tables;
    }

    public void setTables(List<TableData> tables) {
        this.tables = tables;
    }

    public String getText() {
        return text;
    }

    public void setText(String text) {
        this.text = text;
    }

    public DocumentData(List<TableData> tables, String text) {
        this.tables = tables;
        this.text = text;
    }
}
