package ign.minecraft.fabric;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class StationSearchTest {
    @Test
    void listsPassengerTransportAndPreparesTheImportInLatitudeLongitudeOrder() {
        var entries =
                StationSearch.parse(
                        """
                        {"features":[
                          {"geometry":{"type":"Point","coordinates":[2.34879,48.87704]},"properties":{"toponym":"Poissonnière","city":["Paris"],"category":["station de métro","transport"]}},
                          {"geometry":{"type":"Point","coordinates":[2.4,48.9]},"properties":{"toponym":"Place de la Gare","category":["quartier"]}},
                          {"geometry":{"type":"Point","coordinates":[3.4,47.9]},"properties":{"toponym":"Ancienne gare de fret","category":["gare de fret"]}}]}
                        """);
        assertEquals(1, entries.size());
        assertEquals("/minalac importer 48.877040 2.348790 128", entries.getFirst().command());
    }
}
