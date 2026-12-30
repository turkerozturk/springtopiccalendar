package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.attachments.AttachmentStorage;
import com.turkerozturk.dtt.controller.FoodSheetController.Edit;
import com.turkerozturk.dtt.service.TopicTagService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class FoodSheetTest {
    @TempDir Path folder;
    private FoodSheetController sheet;
    private JdbcTemplate db;

    @BeforeEach void setup() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + folder.resolve("foods.db"));
        Flyway.configure().dataSource(source).load().migrate();
        db = new JdbcTemplate(source);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Home',1),(2,'Work',1)");
        db.update("INSERT INTO topics(id,name,category_id,weight,description) VALUES (1,'Milk',1,4,'#food'),(2,'Other',1,1,'#foodie')");
        var files = new AttachmentStorage(db,null,new DataSourceTransactionManager(source));
        sheet = new FoodSheetController(db,new TopicTagService(new NamedParameterJdbcTemplate(db),"en"),files);
    }

    @Test void partialEditsPreserveUnrelatedFieldsAndDoNotCreateEntries() {
        var before = sheet.rows().getBody();
        assertEquals(1,before.rows().size());
        assertEquals(List.of("Home"),before.rows().get(0).tags());
        String updated = "#food\r\nbarcode 00123\r\n\r\nnotes";
        sheet.save(1,new Edit("description","#food",updated));
        sheet.save(1,new Edit("category","1","2"));
        sheet.save(1,new Edit("name","Milk","Milk chocolate"));
        var row = sheet.rows().getBody().rows().get(0);
        assertEquals(new FoodSheetController.Topic(1,"Milk chocolate",2,updated),row.topic());
        assertEquals(List.of("Home"),row.tags());
        assertEquals(4,db.queryForObject("SELECT weight FROM topics WHERE id=1",Integer.class));
        assertEquals(0,db.queryForObject("SELECT count(*) FROM entries",Integer.class));
    }

    @Test void staleEditsInvalidCategoriesAndNonFoodsAreRejected() {
        sheet.save(1,new Edit("description","#food","#food\nprotein 5"));
        for (var edit : List.of(new Edit("description","#food","#food\nfat 7"),
                new Edit("category","1","999"),new Edit("name","Old","New"))) {
            var error = assertThrows(ResponseStatusException.class, () -> sheet.save(1,edit));
            assertEquals(HttpStatus.CONFLICT,error.getStatusCode());
        }
        assertThrows(ResponseStatusException.class, () -> sheet.save(2,new Edit("name","Other","New")));
        assertThrows(ResponseStatusException.class, () -> sheet.save(1,new Edit("description","#food\nprotein 5","#place")));
        assertThrows(ResponseStatusException.class, () -> sheet.save(1,new Edit("weight","4","10")));
        assertEquals("#food\nprotein 5",sheet.rows().getBody().rows().get(0).topic().description());
    }

    @Test void ocrOnlyAcceptsBoundedGrayCropsAndKnownLanguages() {
        assertEquals(4000000,FoodOcrController.pixels(2000,2000,"tur+eng"));
        assertThrows(ResponseStatusException.class, () -> FoodOcrController.pixels(10,10,"other"));
        assertThrows(ResponseStatusException.class, () -> FoodOcrController.pixels(2001,2000,"eng"));
        assertThrows(ResponseStatusException.class, () -> FoodOcrController.pixels(-2,-2,"tur"));
    }
}
