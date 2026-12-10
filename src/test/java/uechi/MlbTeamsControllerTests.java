package uechi;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.ui.ExtendedModelMap;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * 【ソースファイル名】
 * MlbTeamsControllerTests.java
 *
 * 【概要】
 * チーム一覧Controllerのルート、検索条件、分類、年度、エラー時のModelを確認します。
 * HTMLテンプレートが対象外のためControllerを直接呼び出してバックエンド動作を検証します。
 *
 * 【作成日】2026-12-07
 * 【最終更新日】2026-12-07
 *
 * @author masa
 * @version 1.0
 */
class MlbTeamsControllerTests {

    @Test
    void mapsTeamsRouteAndReturnsBackendView() throws Exception {
        // 新規GETルートが指定のURLに結び付いていることを確認します。
        var mapping = MlbController.class.getMethod("teams", String.class, String.class,
                org.springframework.ui.Model.class).getAnnotation(GetMapping.class);
        assertArrayEquals(new String[] {"/mlb/teams"}, mapping.value());

        // 空の正常応答でも指定されたビュー名と地区枠を返します。
        var service = mock(MlbTeamService.class);
        doReturn(List.of()).when(service).getTeams();
        var controller = controller(service);
        var model = new ExtendedModelMap();
        assertEquals("mlb-teams", controller.teams(null, null, model));
        assertEquals(6, ((List<?>) model.get("teamGroups")).size());
        assertEquals(0, model.get("teamCount"));
        assertNull(model.get("season"));
    }

    @Test
    void keepsAllTeamsAndOrdersKnownGroupsAndTeamsByContract() {
        // 入力順を乱し、既知リーグ・地区の不整合データも用意します。
        List<MlbTeamSummary> teams = List.of(
                summary(2, "Zulu", 103, 201, 2026, false),
                summary(3, "Unknown Division", 103, 203, 2026, true),
                summary(1, "Alpha", 103, 201, 2026, true),
                summary(4, "Unknown League", 777, 999, 2026, true));
        var service = mock(MlbTeamService.class);
        when(service.getTeams()).thenReturn(teams);
        var controller = controller(service);
        var model = new ExtendedModelMap();

        // 全件保持、指定6地区順、同地区名順、分類不明保持、年度設定を確認します。
        controller.teams("all", "all", model);
        List<MlbTeamGroup> groups = (List<MlbTeamGroup>) model.get("teamGroups");
        assertEquals(List.of("AL:west", "AL:central", "AL:east", "NL:west", "NL:central", "NL:east", "unknown:unknown"),
                groups.stream().map(group -> group.getLeagueKey() + ":" + group.getDivisionKey()).toList());
        assertEquals(List.of("Alpha", "Zulu"), groups.get(2).getTeams().stream()
                .map(MlbTeamSummary::getName).toList());
        assertEquals(List.of("Unknown Division", "Unknown League"), groups.get(6).getTeams().stream()
                .map(MlbTeamSummary::getName).toList());
        assertEquals(4, model.get("teamCount"));
        assertEquals(2026, model.get("season"));
        verify(service, times(1)).getTeams();
    }

    @Test
    void returnsSeasonOnlyWhenEveryTeamHasSameValidSeason() {
        // 年度が一致する場合だけ単一年度をModelに設定します。
        var service = mock(MlbTeamService.class);
        var controller = controller(service);
        var model = new ExtendedModelMap();
        when(service.getTeams()).thenReturn(List.of(
                summary(1, "A", 103, 200, 2025, true), summary(2, "B", 103, 201, 2025, true)));
        controller.teams(null, null, model);
        assertEquals(2025, model.get("season"));

        // 年度不一致または欠損があれば特定年度と断定しません。
        when(service.getTeams()).thenReturn(List.of(
                summary(1, "A", 103, 200, 2025, true), summary(2, "B", 103, 201, 2026, true)));
        controller.teams(null, null, model);
        assertNull(model.get("season"));
        when(service.getTeams()).thenReturn(List.of(
                summary(1, "A", 103, 200, 2025, true), summary(2, "B", 103, 201, null, true)));
        controller.teams(null, null, model);
        assertNull(model.get("season"));
    }

    @Test
    void prioritizesValidUrlValuesAndValidatesConfiguredDefaultsIndependently() {
        // 設定値を指定し、有効なURL条件が優先されることを確認します。
        var service = mock(MlbTeamService.class);
        doReturn(List.of()).when(service).getTeams();
        var controller = controller(service);
        ReflectionTestUtils.setField(controller, "defaultTeamLeague", "NL");
        ReflectionTestUtils.setField(controller, "defaultTeamDivision", "east");
        var model = new ExtendedModelMap();
        controller.teams("AL", "west", model);
        assertEquals("AL", model.get("selectedLeague"));
        assertEquals("west", model.get("selectedDivision"));

        // 不正なURL値はそれぞれの有効な設定値へ戻します。
        controller.teams("bad", "bad", model);
        assertEquals("NL", model.get("selectedLeague"));
        assertEquals("east", model.get("selectedDivision"));

        // 不正な設定値は個別にallへ戻し、有効なURL条件は維持します。
        ReflectionTestUtils.setField(controller, "defaultTeamLeague", "BAD");
        ReflectionTestUtils.setField(controller, "defaultTeamDivision", "north");
        controller.teams("bad", "west", model);
        assertEquals("all", model.get("selectedLeague"));
        assertEquals("west", model.get("selectedDivision"));

        // 空白のみのURL値は有効値と見なさず設定値を使用します。
        controller.teams(" ", " ", model);
        assertEquals("all", model.get("selectedLeague"));
        assertEquals("all", model.get("selectedDivision"));
    }

    @Test
    void preservesSelectedFiltersAndSeparatesApiFailureFromEmptySuccess() {
        // API取得失敗時は条件と明示的なエラーメッセージを維持します。
        var service = mock(MlbTeamService.class);
        when(service.getTeams()).thenThrow(new IllegalStateException("failure"));
        var controller = controller(service);
        ReflectionTestUtils.setField(controller, "defaultTeamLeague", "all");
        ReflectionTestUtils.setField(controller, "defaultTeamDivision", "all");
        var model = new ExtendedModelMap();
        controller.teams("NL", "central", model);
        assertEquals("NL", model.get("selectedLeague"));
        assertEquals("central", model.get("selectedDivision"));
        assertTrue(model.containsAttribute("errorMessage"));
        assertEquals(0, model.get("teamCount"));
        assertNull(model.get("season"));

        // 正常な空配列ではエラー属性を出さず、空状態として表現します。
        doReturn(List.of()).when(service).getTeams();
        model = new ExtendedModelMap();
        controller.teams(null, null, model);
        assertFalse(model.containsAttribute("errorMessage"));
        assertEquals(0, model.get("teamCount"));
        verify(service, times(2)).getTeams();
    }

    private MlbController controller(MlbTeamService teams) {
        // チーム一覧処理に不要なServiceをモック化してControllerを作成します。
        return new MlbController(mock(MlbGameService.class), mock(MlbStandingsService.class), teams,
                mock(MlbPlayerService.class), mock(MlbPostseasonService.class),
                mock(uechi.assets.MlbAssetModelAssembler.class));
    }

    private MlbTeamSummary summary(long id, String name, int leagueId, int divisionId,
            Integer season, Boolean active) {
        // リーグ・地区・年度の組み合わせを指定できる球団fixtureを作成します。
        return new MlbTeamSummary(id, name, "Club", name, "TST", leagueId, "League", divisionId,
                "Division", "Park", "City", season, active);
    }
}
