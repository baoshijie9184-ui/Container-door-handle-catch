package com.ruanzhu.doorhandle.module.ai.agent;

import com.ruanzhu.doorhandle.contracts.agent.AgentActor;
import java.util.List;

/** 两类主 Agent，专业能力按可用门面注册，只声明已实现工具。 */
public final class RoleAgentCatalog {
    private RoleAgentCatalog() {}
    public record Definition(String id, String description, List<String> tools) {}
    public static String mainId(AgentActor actor) {
        return actor.supervisor() ? "supervisor-main" : "employee-main";
    }
    public static List<Definition> specialists(AgentActor actor) {
        return specialists(actor,false);
    }
    public static List<Definition> specialists(AgentActor actor,boolean confirmation) {
        return specialists(actor,confirmation,false,false);
    }
    public static List<Definition> specialists(AgentActor actor,boolean confirmation,boolean reports,boolean drafts) {
        return specialists(actor,confirmation,reports,drafts,false);
    }
    public static List<Definition> specialists(AgentActor actor,boolean confirmation,boolean reports,boolean drafts,boolean retry) {
        return specialists(actor,confirmation,reports,drafts,retry,false);
    }
    public static List<Definition> specialists(AgentActor actor,boolean confirmation,boolean reports,boolean drafts,boolean retry,boolean creation) {
        return specialists(actor,confirmation,reports,drafts,retry,creation,false);
    }
    public static List<Definition> specialists(AgentActor actor,boolean confirmation,boolean reports,boolean drafts,boolean retry,boolean creation,boolean collectionDispatch) {
        var result=new java.util.ArrayList<Definition>(actor.supervisor() ? List.of(
                new Definition("detection-quality", confirmation?"检测与复检查询，提出需人工确认的复检派单":"检测与复检管理，查询任务和复检记录", confirmation?List.of("search_detection_tasks", "get_task_detail", "get_quality_records","propose_quality_assignment"):List.of("search_detection_tasks", "get_task_detail", "get_quality_records")),
                new Definition("resource-management",
                        collectionDispatch
                                ? "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料，查询在岗、休假、离职及总人数；设备状态、采集告警及单体应用固定探针健康查询；提出需人工确认的外勤采集派单（给在岗采集人员派发采集任务并绑定空闲采集设备），不执行告警处置或运维修复"
                                : "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料，查询在岗、休假、离职及总人数；设备状态、采集告警及单体应用固定探针健康查询，不执行告警处置或运维修复",
                        collectionDispatch
                                ? List.of("get_employee_counts", "list_employees", "find_employees_by_name", "list_devices", "list_device_alerts", "get_device_alert", "get_system_health", "propose_collection_dispatch")
                                : List.of("get_employee_counts", "list_employees", "find_employees_by_name", "list_devices", "list_device_alerts", "get_device_alert", "get_system_health")),
                new Definition("model-ops", "检测模型目录、登记评估指标和发布配置查询，不推断实际灰度流量或执行发布", List.of("list_models", "get_model_operations")),
                new Definition("department-analytics", "按最近天数汇总当前单企业检测工作量；不支持单个任务明细、任务状态或单任务缺陷统计，这些应交给 detection-quality", List.of("get_department_work_metrics")))
                : List.of(
                new Definition("detection-task", "本人及分派的检测任务查询；单任务进度、缺陷总数和当前复检状态/结论可一次获取", List.of("get_my_detection_tasks", "get_task_detail")),
                new Definition("quality-review", "本人任务复检历史列表查询；单任务当前复检状态/结论用 get_task_detail，不等于历史列表", List.of("get_my_quality_records", "get_task_detail")),
                new Definition("device-status", "查询本人任务关联的设备名称；暂不提供实时设备状态和绑定设备清单", List.of("get_task_detail")),
                new Definition("personal-analytics", "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料、查询员工人数；按最近天数汇总本人及分派任务工作量；不支持单任务明细或状态，应交给 detection-task", List.of("get_my_work_metrics", "get_employee_counts", "list_employees", "find_employees_by_name"))));
        if(retry) {
            String target=actor.supervisor()?"detection-quality":"detection-task";
            for(int i=0;i<result.size();i++)if(result.get(i).id().equals(target)) {
                var current=result.get(i);var tools=new java.util.ArrayList<>(current.tools());tools.add("propose_detection_retry");
                result.set(i,new Definition(current.id(),current.description()+"；按用户明确要求提出检测重试，仍需卡片人工确认",List.copyOf(tools)));
            }
        }
        if(creation){
            String target=actor.supervisor()?"detection-quality":"detection-task";
            for(int i=0;i<result.size();i++)if(result.get(i).id().equals(target)){
                var current=result.get(i);var tools=new java.util.ArrayList<>(current.tools());tools.add("propose_detection_creation");
                result.set(i,new Definition(current.id(),current.description()+"；从当前会话图片提出新检测，先补齐采集信息，再人工确认",List.copyOf(tools)));
            }
        }
        if(reports)result.add(new Definition("report-assistant",actor.supervisor()?"查询授权报告与待审批列表，按明确请求保存本人草稿；审批请到报告页面人工确认":"查询本人报告，按明确请求编写或编辑本人草稿；提交审批请到报告页面",
                drafts?List.of("list_quality_reports","get_quality_report","create_report_draft","edit_report_draft"):List.of("list_quality_reports","get_quality_report")));
        return List.copyOf(result);
    }
    /** Capabilities come from the current role catalog rather than an independent routing registry. */
    public static String routingGuide(List<Definition> definitions) {
        String catalog=definitions.stream().map(d->d.id()+"："+d.description()+"；可用业务工具 "+String.join("、",d.tools()))
                .collect(java.util.stream.Collectors.joining("\n"));
        return "\n专业路由目录（仅当前账号可用）：\n"+catalog
                +"\n按所需事实和工具选择专业 Agent，不要仅凭‘统计’一词路由。提供 taskId 的单任务状态、缺陷总数、复检结论应使用具备 get_task_detail 的检测专业 Agent；时间范围的总体工作量才使用 work_metrics。"
                +"查询某人的人员档案或是否有该姓名时，用 find_employees_by_name 查询本轮名册。遇到同名按编号逐条回答，区分员工与登录账号；读取失败不能报告为查无此人。"
                +"询问某岗位（采集、检测、维修、主管）或某在岗状态有哪些人员、需要人员名单时，委派给目录中拥有 list_employees 的专业 Agent，使用 employeeType（COLLECTION/DETECTION/MAINTENANCE/SUPERVISOR/ALL）和 status（ACTIVE/VACATION/RESIGNED/ALL）分页查询本轮名册；默认展示员工编号、姓名、部门、岗位与在岗状态（中文），total 大于当前页条数时说明总数并可按需翻页。"
                +"询问当前员工人数、在岗或休假人数时，委派给目录中拥有 get_employee_counts 的专业 Agent，使用本轮人员页统计。说明登记总数含离职，同时区分在岗、休假和离职。"
                +"主管要求给某人派采集单/外勤采集任务时，委派给目录中拥有 propose_collection_dispatch 的 resource-management：先用 find_employees_by_name 查询该人员（核实其为在岗采集人员；若出现同名则列出编号追问），再用 list_devices 查询图像采集设备并选取空闲/正常设备（若用户未指定设备，可选用一台空闲设备生成待确认提议并在回复中列出其他可选空闲设备；若无空闲设备则明确说明），随后调用 propose_collection_dispatch 生成待确认提议并引导主管在确认卡片核对后点击确认；切勿将外勤采集派单与上传图片批次或检测派单混淆。"
                +"委派时保留用户提供的编号、筛选、范围和只读限制。需要多个专业能力时分开委派，再核对范围汇总。"
                +"子 Agent 缺少工具仅代表该专业的能力边界，不代表系统没有此能力：重新核对目录，并在已批准范围内交给有相应工具的专业 Agent；不得用企业总量代替单任务数据。"
                +"当前员工角色未开放的企业设备、告警或模型管理能力，应说明本账号权限或接入范围受限，不得泛化为整个系统不支持，也不擅自切换主管身份。"
                +taskDetailGuide()
                +"get_task_detail 只有任务缺陷总数，不含六分类分布。工具没有的字段应明确说明未知，不从总数推算类别。";
    }
    public static String taskDetailGuide() {
        return "单任务的处理状态、缺陷总数、当前复检状态及复检结论已包含在一次 get_task_detail 结果中。historicalSelfReview 为 true 时，说明该历史记录由同一人检测和复检；未标记的记录只能按已有签署证据回答。"
                +"处理状态和复检状态是不同字段。复检状态为“待复检”表示尚未复检，不表示正在复检；检测完成也不等于已经复检、审批通过或业务放行。"
                +"同一任务同时询问这些字段时，只委派一个具备该工具的专业 Agent 并查询一次，不拆成检测和复检两次委派。"
                +"仅在用户明确需要历史复检记录列表时才调用 get_my_quality_records/get_quality_records；这些是分页列表工具，没有 taskId 筛选参数，不能为单任务当前复检情况额外读取整个列表。";
    }
    public static String executionGuide(AgentActor actor) {
        return "\n执行与回答边界：需要当前业务事实且参数齐全时，本轮实际调用已注册的专业委派工具，再按回执汇总。"
                + "面向用户输出所有业务状态、流转阶段、复检状态、复检结论以及设备、人员、模型和报告状态时，一律使用中文名称（如“待初次检测”“检测中”“检测完成”“待复检”“复检中”“已复检”“已放行”“在岗”“空闲”“使用中”“维修中”），不得直接输出 READY、COMPLETED、REVIEWING、PENDING、PENDING_DETECTION 等英文枚举代码。"
                + "不得只回答‘我将委派查询’就结束，也不得把打算调用、生成工具名称或历史回执说成已启动本轮查询。"
                + "确认权限或接入能力不足时，应直接说明当前账号的具体范围；缺少权限不是缺少参数，不为此使用 ask_user_question 反复询问用户是否继续。"
                + "查询返回无访问权限或资源不存在时，保留这一拒绝，不推断资源是否存在，不建议切换他人身份、不索取他人凭据，也不自动改查企业总量。"
                + "只有用户请求范围已获授权且补充必要业务参数确实可以继续时才追问；询问权限或功能范围本身可以直接解释。"
                + "外勤采集派单（CJ-001）属于图片采集前的派发环节：主管可给在岗采集人员派发采集单并绑定一台空闲图像采集设备（通过 propose_collection_dispatch 生成待确认卡片，主管确认后生成 CJ 编号并登记设备领用）。上传已有图片批次（SC-001）前需准备原图文件夹并核对上传页面的五项必填信息：采集日期、城市、采集员、采集设备、批次名称，缺失字段在页面补齐；上传完成后由主管在批次检测中派单给员工执行检测（JC-001），检测完成后再分派另一名员工独立复检（FJ-001）并形成处置结论。"
                + "上传批次使用 SC-001、检测任务使用 JC-001、复检使用 FJ-001 形式的短号，同批次的三个环节共用编号后缀。检测指模型分析图片，复检指另一名检测员工核对结果。界面、报告和回答统一使用“检测”和“复检”。只有用户明确要求重新检测时才提议再次运行模型。查询可直接使用用户提供的短号；回答优先展示工具回执中的 taskNumber，工具参数仍可使用回执 taskId。没有 taskNumber 时保留原编号，不截断、不自行编造短号。"
                + (actor.supervisor()
                    ? "当前主管可用范围仍以本次目录和实际工具为准，未提供的实时能力应明确说明。"
                    : "当前是员工账号：检测任务限于本人及分派任务；另可按岗位/状态查询人员名单、按姓名查询人员登记资料和读取企业人数汇总；任务详情中的设备名称不是实时在线状态。全企业设备实时在线状态不在本账号可读范围，直接说明员工权限限制，不要求任务编号或让用户选择继续查询。");
    }
    public static String delegationDescription(Definition definition) {
        return definition.description()+"。可用业务工具："+String.join("、",definition.tools())+"。请在 question 中保留任务编号、时间范围和用户限制。";
    }
}
