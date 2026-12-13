package io.harbordesk.importing;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class CargoSheetConfig {

  @Bean
  CargoSheet cargoSheet(
    ObjectMapper json,
    @Value("${desk.sheet.mcp}") String server,
    @Value("${desk.sheet.id}") String sheetId,
    @Value("${desk.sheet.token}") String token,
    @Value("${desk.demo}") boolean demo
  ) {
    if (!sheetId.isBlank() && !token.isBlank()) return new GoogleCargoSheet(
      json,
      server,
      sheetId,
      token
    );
    if (demo) return new DemoCargoSheet();
    throw new IllegalStateException("请配置 GOOGLE_SHEET_ID 和 GOOGLE_ACCESS_TOKEN");
  }
}
