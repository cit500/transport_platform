package com.plantplatform.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class HeavySimulationServiceTest {
    private final AdminService admin=mock(AdminService.class);
    private final AnalysisStore store=mock(AnalysisStore.class);
    private final Map<String,Object> asset=new LinkedHashMap<>(Map.of("id",7L,"assetName","测试桥","assetType","BRIDGE",
            "serviceStatus","IN_SERVICE","detail",Map.of("design_load_ton",55,"deck_width_m",19.5)));
    private final Map<String,Object> vehicle=Map.of("profileName","测试车辆","grossWeightTon",100,"vehicleLengthM",18,
            "vehicleWidthM",3.2,"vehicleHeightM",4.5,"axleCount",6,"plannedSpeedKmh",30);
    private HeavySimulationService service() {
        when(admin.asset(7)).thenReturn(asset); when(store.start(anyString(),anyString(),anyMap())).thenReturn(42L);
        return new HeavySimulationService(admin,store,new ObjectMapper(),new HeavyRuleEvaluator());
    }
    private Map<String,Object> saveInput(Map<String,Object> draft) {
        return new LinkedHashMap<>(Map.of("draftToken",draft.get("draftToken"),"scenarioId","scenario-test-1","vehicle",vehicle));
    }
    @Test void draftIsReadOnlyAndSavedOverrideIsIsolatedFromOfficialHeavyResults() {
        var service=service();
        var draft=service.assess(7,Map.of("vehicle",vehicle,"scenarioId","scenario-test-1"));
        assertEquals("BLOCKED",draft.get("algorithmStatus")); assertEquals(false,draft.get("simulated"));
        assertEquals(HeavyRuleEvaluator.METHOD,draft.get("method"));
        verifyNoInteractions(store);
        var input=saveInput(draft); input.put("overrideStatus","PASS"); input.put("overrideReason","演示人工调整");
        var saved=service.save(input);
        assertEquals("BLOCKED",saved.get("algorithmStatus")); assertEquals("PASS",saved.get("effectiveStatus"));
        assertEquals("MANUAL_OVERRIDE",saved.get("source")); assertEquals(42L,saved.get("savedAssessmentId"));
        verify(store).start(eq("OTHER"),anyString(),anyMap());
        verify(store).addResult(eq(42L),eq("ASSET"),eq("HEAVY_RULE"),eq("7"),eq("PASS"),isNull(),anyMap());
    }
    @Test void rejectsTamperedDraftChangedVehicleAndMissingManualReason() {
        var service=service(); var draft=service.assess(7,Map.of("vehicle",vehicle,"scenarioId","scenario-test-1"));
        var invalid=saveInput(draft); invalid.put("draftToken",draft.get("draftToken")+"bad");
        assertThrows(IllegalArgumentException.class,()->service.save(invalid));
        var changed=saveInput(draft); var newVehicle=new LinkedHashMap<>(vehicle); newVehicle.put("grossWeightTon",120); changed.put("vehicle",newVehicle);
        assertThrows(IllegalArgumentException.class,()->service.save(changed));
        var manual=saveInput(draft); manual.put("overrideStatus","PASS");
        assertThrows(IllegalArgumentException.class,()->service.save(manual)); verifyNoInteractions(store);
    }
    @Test void rejectsChangedAssetClosedAssetAndWrongScenario() {
        var service=service();var draft=service.assess(7,Map.of("vehicle",vehicle,"scenarioId","scenario-test-1"));
        var wrong=saveInput(draft);wrong.put("scenarioId","scenario-test-2");
        assertThrows(IllegalArgumentException.class,()->service.save(wrong));
        asset.put("detail",Map.of("design_load_ton",120,"deck_width_m",19.5));
        assertThrows(IllegalArgumentException.class,()->service.save(saveInput(draft)));
        asset.put("serviceStatus","CLOSED");
        assertThrows(IllegalArgumentException.class,()->service.assess(7,Map.of("vehicle",vehicle,"scenarioId","scenario-test-1")));
        verifyNoInteractions(store);
    }
    @Test void restoringSavedResultRetainsOriginalAndCreatesHistory() {
        var service=service();var draft=service.assess(7,Map.of("vehicle",vehicle,"scenarioId","scenario-test-1"));
        var manual=saveInput(draft);manual.put("overrideStatus","PASS");manual.put("overrideReason","演示调整");
        var first=service.save(manual);when(store.result(42,"OTHER")).thenReturn(first);
        var restored=service.save(Map.of("savedAssessmentId",42,"scenarioId","scenario-test-1","vehicle",vehicle));
        assertEquals("BLOCKED",restored.get("effectiveStatus"));assertEquals("RULE_CHECK",restored.get("source"));
        assertEquals(42L,restored.get("parentAssessmentId"));assertEquals("PASS",first.get("effectiveStatus"));
    }
    @Test void validatesVehicleAndDeterministicOutput() {
        assertThrows(IllegalArgumentException.class,()->HeavySimulationService.normalizeVehicle(Map.of("axleCount",1.5)));
        var real=service();
        assertEquals("BLOCKED",real.evaluateParameters(asset,vehicle));
        asset.put("detail",Map.of("design_load_ton",150,"deck_width_m",19.5));
        assertEquals("PASS",real.evaluateParameters(asset,vehicle));
        verifyNoInteractions(store);
    }
    @Test void reusesOnlySavedResultsWithMatchingScenarioVehicleAndAssetVersion() {
        var service=service();
        var draft=service.assess(7,Map.of("vehicle",vehicle,"scenarioId","scenario-test-1"));
        var saved=service.save(saveInput(draft));
        when(store.result(42,"OTHER")).thenReturn(saved);
        var input=new LinkedHashMap<String,Object>(Map.of("vehicle",vehicle,"scenarioId","scenario-test-1",
                "savedAssessmentIds",List.of(42)));
        assertEquals(List.of(42L),service.validateSaved(input).get("validAssessmentIds"));
        input.put("scenarioId","scenario-test-2");
        assertEquals(List.of(),service.validateSaved(input).get("validAssessmentIds"));
        input.put("scenarioId","scenario-test-1");
        var changedVehicle=new LinkedHashMap<>(vehicle);changedVehicle.put("grossWeightTon",120);
        input.put("vehicle",changedVehicle);
        assertEquals(List.of(),service.validateSaved(input).get("validAssessmentIds"));
        input.put("vehicle",vehicle);asset.put("detail",Map.of("design_load_ton",120,"deck_width_m",19.5));
        assertEquals(List.of(),service.validateSaved(input).get("validAssessmentIds"));
    }

    @Test void batchAssessEvaluatesMultipleAssetsSkipsClosedAndPersistsEach() {
        var service = service();
        Map<String, Object> closedAsset = new LinkedHashMap<>(Map.of("id", 8L, "assetName", "停用桥", "assetType", "BRIDGE",
                "serviceStatus", "CLOSED", "detail", Map.of("design_load_ton", 100)));
        when(admin.asset(8)).thenReturn(closedAsset);
        when(store.start(eq("OTHER"), anyString(), anyMap())).thenReturn(101L);

        var batch = service.batchAssess(Map.of(
                "scenarioId", "scenario-test-1",
                "vehicle", vehicle,
                "assetIds", List.of(7, 8)
        ));
        assertEquals(1, batch.get("count"));
        List<?> items = (List<?>) batch.get("items");
        assertEquals(1, items.size());
        Map<?, ?> first = (Map<?, ?>) items.get(0);
        assertEquals("BLOCKED", first.get("effectiveStatus"));
        assertEquals("RULE_CHECK", first.get("source"));
        assertEquals(101L, first.get("savedAssessmentId"));
        verify(store).addResult(eq(101L), eq("ASSET"), eq("HEAVY_RULE"), eq("7"), eq("BLOCKED"), isNull(), anyMap());
    }
}
