package com.ruanzhu.doorhandle.module.ai.testsupport;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import java.nio.file.Path;

/** Explicit local runner for this feature. Existing host admission and defaults remain unchanged. */
final class LocalTaskNumberActionMysql {
 private LocalTaskNumberActionMysql(){}
 static DriverManagerDataSource open(String file)throws Exception{
  if(file==null||!Path.of(file).isAbsolute())throw new SecurityException("Absolute owned fixture config required");
  var config=new ObjectMapper().readTree(Path.of(file).toFile()).path("action");
  String db=config.path("database").asText(),url=config.path("url").asText(),user=config.path("username").asText();
  if(!"local-disposable-task-number-actions".equals(config.path("scope").asText())||!db.matches("action_verify_[a-f0-9]{12}")||!user.equals("stage_action_verify")
   ||!url.matches("jdbc:mysql://127\\.0\\.0\\.1:[1-9][0-9]{3,4}/"+db+"\\?sslMode=DISABLED&allowPublicKeyRetrieval=true&serverTimezone=UTC"))throw new SecurityException("Only an explicit disposable local action fixture is accepted");
  var source=new DriverManagerDataSource(url,user,config.path("password").asText());
  var actual=new JdbcTemplate(source).queryForMap("SELECT DATABASE() db,CURRENT_USER() account,@@server_uuid uuid");
  if(!db.equals(actual.get("db"))||!actual.get("account").toString().startsWith(user+"@")||!config.path("serverUuid").asText().equals(actual.get("uuid")))throw new SecurityException("Local fixture identity changed");
  return source;
 }
}
