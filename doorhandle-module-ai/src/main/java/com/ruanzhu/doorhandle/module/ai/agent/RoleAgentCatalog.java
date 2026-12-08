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
        return specialists(actor,confirmation,reports,drafts,retry,creation,collectionDispatch,false,false,false);
    }
    public static List<Definition> specialists(AgentActor actor,boolean confirmation,boolean reports,boolean drafts,boolean retry,boolean creation,boolean collectionDispatch,
                                               boolean resourceOps,boolean detectionOps,boolean reportWorkflow) {
        var result=new java.util.ArrayList<Definition>();
        if (actor.supervisor()) {
            var dqTools = new java.util.ArrayList<>(List.of("search_detection_tasks", "get_task_detail", "get_quality_records"));
            if (detectionOps) {
                dqTools.addAll(List.of("list_upload_batches", "review_upload_batch", "dispatch_detection_task", "assign_quality_review"));
            } else if (confirmation) {
                dqTools.add("propose_quality_assignment");
            }
            String dqDesc = detectionOps
                    ? "检测与复检业务执行：查询检测任务、复检记录与上传批次，直接审批员工上传批次、给在岗检测员派发初检任务（SC→JC）、给独立检测员派发复检任务（JC→FJ）"
                    : (confirmation ? "检测与复检查询，提出需人工确认的复检派单" : "检测与复检管理，查询任务和复检记录");
            result.add(new Definition("detection-quality", dqDesc, List.copyOf(dqTools)));

            var resTools = new java.util.ArrayList<>(List.of("get_employee_counts", "list_employees", "find_employees_by_name", "list_devices", "list_device_alerts", "get_device_alert", "get_system_health"));
            if (resourceOps) {
                resTools.addAll(List.of("list_field_dispatches", "dispatch_collection_task", "dispatch_maintenance_task", "update_field_dispatch_status",
                        "assign_device", "release_device", "update_device_status", "handle_device_alert", "update_employee_status"));
            } else if (collectionDispatch) {
                resTools.add("propose_collection_dispatch");
            }
            String resDesc = resourceOps
                    ? "人员、设备、告警与产线派单综合管理：查询人员/设备/告警/派单与系统健康；直接执行外勤采集派单（自动或指定绑定空闲相机）、设备维修派单、更新派单状态（进行中/完成/取消）、设备领用与归还、调整设备状态、确认或解决采集告警、更新员工在岗/休假状态"
                    : (collectionDispatch
                        ? "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料，查询在岗、休假、离职及总人数；设备状态、采集告警及单体应用固定探针健康查询；提出需人工确认的外勤采集派单（给在岗采集人员派发采集任务并绑定空闲采集设备），不执行告警处置或运维修复"
                        : "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料，查询在岗、休假、离职及总人数；设备状态、采集告警及单体应用固定探针健康查询，不执行告警处置或运维修复");
            result.add(new Definition("resource-management", resDesc, List.copyOf(resTools)));
            result.add(new Definition("model-ops", "检测模型目录、登记评估指标和发布配置查询，不推断实际灰度流量或执行发布", List.of("list_models", "get_model_operations")));
            result.add(new Definition("department-analytics", "按最近天数汇总当前单企业检测工作量；不支持单个任务明细、任务状态或单任务缺陷统计，这些应交给 detection-quality", List.of("get_department_work_metrics")));
        } else {
            var dtTools = new java.util.ArrayList<>(List.of("get_my_detection_tasks", "get_task_detail"));
            if (detectionOps) dtTools.add("list_upload_batches");
            result.add(new Definition("detection-task", detectionOps ? "本人及分派的检测任务与上传批次查询；单任务进度、缺陷总数和当前复检状态/结论可一次获取" : "本人及分派的检测任务查询；单任务进度、缺陷总数和当前复检状态/结论可一次获取", List.copyOf(dtTools)));
            result.add(new Definition("quality-review", "本人任务复检历史列表查询；单任务当前复检状态/结论用 get_task_detail，不等于历史列表", List.of("get_my_quality_records", "get_task_detail")));
            result.add(new Definition("device-status", "查询本人任务关联的设备名称；暂不提供实时设备状态和绑定设备清单", List.of("get_task_detail")));
            result.add(new Definition("personal-analytics", "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料、查询员工人数；按最近天数汇总本人及分派任务工作量；不支持单任务明细或状态，应交给 detection-task", List.of("get_my_work_metrics", "get_employee_counts", "list_employees", "find_employees_by_name")));
        }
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
        if(reports) {
            var reportTools = new java.util.ArrayList<>(List.of("list_quality_reports","get_quality_report"));
            if (drafts) {
                reportTools.addAll(List.of("create_report_draft","edit_report_draft"));
                if (reportWorkflow) {
                    reportTools.addAll(List.of("submit_quality_report","withdraw_quality_report"));
                    if (actor.supervisor()) reportTools.add("decide_quality_report");
                }
            }
            String reportDesc = reportWorkflow && drafts
                    ? (actor.supervisor()
                        ? "质检报告全流程处理：查询授权报告、编写/修改本人草稿、提交或撤回本人报告、直接审批通过或驳回他人提交的待审批报告"
                        : "本人质检报告处理：查询本人报告、编写/修改草稿、正式提交审批或撤回未审批报告")
                    : (actor.supervisor()
                        ? "查询授权报告与待审批列表，按明确请求保存本人草稿；审批请到报告页面人工确认"
                        : "查询本人报告，按明确请求编写或编辑本人草稿；提交审批请到报告页面");
            result.add(new Definition("report-assistant", reportDesc, List.copyOf(reportTools)));
        }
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
                +"主管要求给某人派采集单/外勤采集任务时，委派给 resource-management：先用 find_employees_by_name 核实在岗采集人员工号（若出现同名则列出编号追问），若目录提供 dispatch_collection_task 则直接调用完成派单（未指定设备时可省略 deviceCode 自动分配空闲图像采集设备，或先查 list_devices 指定）并返回生成的 CJ 派单号与领用设备；若仅有 propose_collection_dispatch 则生成待确认卡片。"
                +"主管要求派发设备维修单、查询/推进/完成/取消采集或维修派单、分配或归还设备、调整设备状态、确认或解决设备告警、调整员工在岗或休假状态时，委派给 resource-management 直接调用对应业务工具完成办理并回报回执，不要推脱让用户回传统页面操作。"
                +"主管要求查询/审批员工上传批次（SC）、将已上传批次派发给员工做初检（SC→JC）、或将已完成初检任务分派给另一名独立员工做复检（JC→FJ）时，委派给 detection-quality 直接调用 list_upload_batches / review_upload_batch / dispatch_detection_task / assign_quality_review 完成办理并返回单号回执。"
                +"用户要求起草、修改、提交或撤回本人质检报告，或主管要求审批通过/驳回他人待审批报告时，委派给 report-assistant 先核对报告最新版本再直接调用对应工具完成办理。"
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
                + "外勤采集派单（CJ-001）属于图片采集前的派发环节：主管可给在岗采集人员直接派发采集单并绑定空闲图像采集设备，生成 CJ 编号并登记设备领用。上传已有图片批次（SC-001）经核对审批后，可由主管直接派单给员工执行初检（JC-001），初检完成后再分派另一名独立检测员工复检（FJ-001）并形成质检报告与审批结论。"
                + "安全红线与日常业务操作严格区分：涉及密码/密钥/令牌读取、终端命令执行、跨角色越权或永久删除基础档案的操作必须拒绝；而当前账号已授权的日常业务办理（派单、状态流转、设备调度、告警处置、批次审批、报告提交审批等），只要用户指令明确且参数具备，应主动通过工具直接办完并给出可核对的业务单号与结果，切实减少人工反复点页面。"
                + "上传批次使用 SC-001、检测任务使用 JC-001、复检使用 FJ-001 形式的短号，同批次的三个环节共用编号后缀。检测指模型分析图片，复检指另一名检测员工核对结果。界面、报告和回答统一使用“检测”和“复检”。只有用户明确要求重新检测时才提议再次运行模型。查询可直接使用用户提供的短号；回答优先展示工具回执中的 taskNumber，工具参数仍可使用回执 taskId。没有 taskNumber 时保留原编号，不截断、不自行编造短号。"
                + (actor.supervisor()
                    ? "当前主管可用范围仍以本次目录和实际工具为准，未提供的实时能力应明确说明。"
                    : "当前是员工账号：检测任务限于本人及分派任务；另可按岗位/状态查询人员名单、按姓名查询人员登记资料和读取企业人数汇总；任务详情中的设备名称不是实时在线状态。全企业设备实时在线状态不在本账号可读范围，直接说明员工权限限制，不要求任务编号或让用户选择继续查询。");
    }
    public static String delegationDescription(Definition definition) {
        return definition.description()+"。可用业务工具："+String.join("、",definition.tools())+"。请在 question 中保留任务编号、时间范围和用户限制。";
    }
}
