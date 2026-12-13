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
        return specialists(actor,confirmation,reports,drafts,retry,creation,collectionDispatch,resourceOps,detectionOps,reportWorkflow,false,false);
    }
    public static List<Definition> specialists(AgentActor actor,boolean confirmation,boolean reports,boolean drafts,boolean retry,boolean creation,boolean collectionDispatch,
                                               boolean resourceOps,boolean detectionOps,boolean reportWorkflow,boolean modelOps,boolean systemOps) {
        var result=new java.util.ArrayList<Definition>();
        if (actor.supervisor()) {
            var dqTools = new java.util.ArrayList<>(List.of("search_detection_tasks", "get_task_detail", "get_quality_records"));
            if (detectionOps) {
                dqTools.addAll(List.of("list_upload_batches", "manage_upload_batch", "dispatch_detection_task",
                        "operate_detection_task", "assign_quality_review", "submit_quality_stage",
                        "list_duplicate_tickets", "resolve_duplicate_ticket"));
            } else if (confirmation) {
                dqTools.add("propose_quality_assignment");
            }
            String dqDesc = detectionOps
                    ? "检测与复检全流程业务执行：查询检测任务/复检记录/上传批次/重复图片复查，直接审批上传批次、派发或改派初检任务（SC→JC）、启动或重跑检测、派发复检（JC→FJ，支持由其他检测员或初检本人/主管复检）、提交复检结论/质量处置/返工结果、处理重复图片复查"
                    : (confirmation ? "检测与复检查询，提出需人工确认的复检派单" : "检测与复检管理，查询任务和复检记录");
            result.add(new Definition("detection-quality", dqDesc, List.copyOf(dqTools)));

            var resTools = new java.util.ArrayList<>(List.of("get_employee_counts", "list_employees", "find_employees_by_name", "list_devices", "list_device_alerts", "get_device_alert", "get_system_health"));
            if (resourceOps) {
                resTools.addAll(List.of("list_field_dispatches", "list_device_usage_records",
                        "dispatch_collection_task", "dispatch_maintenance_task", "update_field_dispatch_status",
                        "handle_device_alert", "manage_employee", "manage_device"));
            } else if (collectionDispatch) {
                resTools.add("propose_collection_dispatch");
            }
            String resDesc = resourceOps
                    ? "人员、设备、使用记录、告警与产线派单全功能管理：人员与设备增删改查、员工在岗状态变更、设备领用与归还、使用记录查询、采集告警确认与解决、外勤采集派单（CJ）、设备维修派单（MNT）及派单状态推进/完成/取消"
                    : (collectionDispatch
                        ? "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料，查询在岗、休假、离职及总人数；设备状态、采集告警及单体应用固定探针健康查询；提出需人工确认的外勤采集派单（给在岗采集人员派发采集任务并绑定空闲采集设备），不执行告警处置或运维修复"
                        : "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料，查询在岗、休假、离职及总人数；设备状态、采集告警及单体应用固定探针健康查询，不执行告警处置或运维修复");
            result.add(new Definition("resource-management", resDesc, List.copyOf(resTools)));

            var modelTools = new java.util.ArrayList<>(List.of("list_models", "get_model_operations"));
            if (modelOps) {
                modelTools.add("manage_detection_model");
            }
            result.add(new Definition("model-ops",
                    modelOps ? "检测模型全生命周期管理：查询模型列表与运行指标，直接发布、设为默认、停用、下线、校验或删除模型，更新模型信息、登记评估指标及配置灰度/A-B/回滚策略"
                             : "检测模型目录、登记评估指标和发布配置查询，不推断实际灰度流量或执行发布",
                    List.copyOf(modelTools)));

            var analyticsTools = new java.util.ArrayList<>(List.of("get_department_work_metrics"));
            if (detectionOps) analyticsTools.add("get_dashboard_overview");
            result.add(new Definition("department-analytics",
                    detectionOps ? "首页总览与企业级统计分析：查询检测趋势、六分类缺陷分布、地区采集统计、模型使用统计、复检处置统计与待办工作量汇总"
                                 : "按最近天数汇总当前单企业检测工作量；不支持单个任务明细、任务状态或单任务缺陷统计，这些应交给 detection-quality",
                    List.copyOf(analyticsTools)));
            if (systemOps) {
                result.add(new Definition("system-admin",
                        "组织部门、账号权限、个人资料审批与系统审计日志管理：查询/新增部门，分页查登录账号，关联或解绑账号与员工，修改账号角色或启停状态，审批员工个人资料修改申请，查询系统业务审计日志",
                        List.of("list_departments", "create_department", "list_accounts", "manage_account",
                                "list_profile_change_requests", "manage_profile_request", "list_operations_audit")));
            }
        } else {
            var dtTools = new java.util.ArrayList<>(List.of("get_my_detection_tasks", "get_task_detail"));
            if (detectionOps) {
                dtTools.addAll(List.of("list_upload_batches", "manage_upload_batch", "operate_detection_task"));
            }
            result.add(new Definition("detection-task",
                    detectionOps ? "本人及分派的检测任务全流程操作：查任务详情与上传批次、提交本人上传批次审批、启动模型检测、重跑检测任务"
                                 : "本人及分派的检测任务查询；单任务进度、缺陷总数和当前复检状态/结论可一次获取",
                    List.copyOf(dtTools)));

            var qrTools = new java.util.ArrayList<>(List.of("get_my_quality_records", "get_task_detail"));
            if (detectionOps) {
                qrTools.add("submit_quality_stage");
            }
            result.add(new Definition("quality-review",
                    detectionOps ? "本人复检与返工业务办理：查复检历史、提交复检结论、提交质量处置意见、提交返工完成结果"
                                 : "本人任务复检历史列表查询；单任务当前复检状态/结论用 get_task_detail，不等于历史列表",
                    List.copyOf(qrTools)));

            var devTools = new java.util.ArrayList<>(List.of("get_task_detail"));
            if (resourceOps) devTools.add("list_device_usage_records");
            result.add(new Definition("device-status",
                    resourceOps ? "查询本人任务关联设备及设备领用/归还使用记录"
                                : "查询本人任务关联的设备名称；暂不提供实时设备状态和绑定设备清单",
                    List.copyOf(devTools)));

            var paTools = new java.util.ArrayList<>(List.of("get_my_work_metrics", "get_employee_counts", "list_employees", "find_employees_by_name"));
            if (detectionOps) paTools.add("get_dashboard_overview");
            result.add(new Definition("personal-analytics",
                    detectionOps ? "个人工作量统计、首页统计总览、人员名单查询与企业人数查询"
                                 : "按岗位与在岗状态分页查询人员名单、按姓名查找人员登记资料、查询员工人数；按最近天数汇总本人及分派任务工作量；不支持单任务明细或状态，应交给 detection-task",
                    List.copyOf(paTools)));
            if (systemOps) {
                result.add(new Definition("personal-account",
                        "本人资料与系统记录办理：查看企业部门与本人档案、提交或撤回个人资料修改申请、查询本人业务审计日志",
                        List.of("list_departments", "get_personal_profile", "manage_profile_request",
                                "list_profile_change_requests", "list_operations_audit")));
            }
        }
        if(retry && !detectionOps) {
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
            if (reportWorkflow) reportTools.add("get_report_audit_trail");
            if (drafts) {
                reportTools.addAll(List.of("create_report_draft","edit_report_draft"));
                if (reportWorkflow) {
                    reportTools.addAll(List.of("submit_quality_report","save_and_submit_review_report","withdraw_quality_report","revise_quality_report"));
                    if (actor.supervisor()) reportTools.add("decide_quality_report");
                }
            }
            String reportDesc = reportWorkflow && drafts
                    ? (actor.supervisor()
                        ? "质检报告全流程处理：查询授权报告与审批历史、填写/保存/修订待提交报告（初检报告随初检保存无需单独审批，复检完成后一并保存初检与复检报告并提交主管终审）、撤回未审报告、直接审批通过或驳回待审批报告"
                        : "本人质检报告全流程处理：查询本人报告与审批历史、填写/保存/修订待提交报告、复检完成后提交主管终审或撤回未审报告")
                    : (actor.supervisor()
                        ? "查询授权报告与待审批列表，按明确请求保存本人待提交报告；审批请到报告页面人工确认"
                        : "查询本人报告，按明确请求填写或修改本人待提交报告；提交审批请到报告页面");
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
                +"主管要求派发设备维修单、查询/推进/完成/取消采集或维修派单、新增/编辑/删除人员或设备、分配或归还设备、查询设备使用记录、调整设备状态、确认或解决设备告警、调整员工状态时，委派给 resource-management 直接调用对应业务工具完成办理并回报回执，不要推脱让用户回传统页面操作。"
                +"用户要求查询/提交/审批上传批次（SC）、派发/改派/启动/重跑初检任务（SC→JC）、分派复检（JC→FJ）、提交复检结论/质量处置/返工结果、查询或处理重复检测记录时，委派给 detection-quality（主管）或 detection-task/quality-review（员工）直接办理。"
                +"主管要求发布/设为默认/停用/下线/校验/删除检测模型、修改模型信息、登记评估指标或配置灰度/回滚策略时，委派给 model-ops 直接办理。"
                +"用户要求查看首页总览统计、检测趋势、六分类缺陷分布、地区或模型统计时，委派给 department-analytics（主管）或 personal-analytics（员工）调用 get_dashboard_overview。"
                +"用户要求查询/新增部门、查询账号列表、关联/解绑账号员工、调整账号角色/启停、查看/提交/撤回/审批个人资料修改申请、查询系统审计日志时，委派给 system-admin（主管）或 personal-account（员工）直接办理。"
                +"用户要求起草、修改、修订、提交或撤回本人质检报告、查看报告审批历史，或主管要求审批通过/驳回待审批报告时（含主管本人提交的报告，须填写审批意见），委派给 report-assistant 先核对报告最新版本再直接调用对应工具完成办理。"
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
    /** 直连业务工具模式下的精简使用说明（主 Agent 直连日常工具，工作报告等长流程自主决定是否派生子智能体）。 */
    public static String directToolGuide() {
        return "\n执行模式：日常业务查询与常规办理工具已直接挂在你的工具列表中，无需中转委派，直接调用当场出结果。"
                + "是否派生子智能体由你自主判断：编写、修订、深度汇总、提交/撤回或审批工作/质检报告时，调用一次 spawn_work_report_subagent 派生干净上下文的工作报告子智能体专注完成（当用户要求完成复检并提交复检报告审核时，须先通过 get_task_detail 核对复检状态：若仍为「待复检」，必须先由你调用 submit_quality_stage（stage=REVIEW）完成任务复检核验，再将任务编号、检测与复检结果及送审要求一次性传给报告子智能体一步办结，不要跳过复检核验直接送审，也不要拆成多次委派）；快速查看报告列表、单份详情或审批历史请直接调用 list_quality_reports / get_quality_report / get_report_audit_trail，不要为此派生子智能体。"
                + "查岗位人员名单用 list_employees，查单人用 find_employees_by_name，查人数用 get_employee_counts；查单任务详情用 get_task_detail（勿用 work_metrics 替代）；派采集单先核实工号再调 dispatch_collection_task（未指定设备可省略 deviceCode 自动分配）。"
                + taskDetailGuide()
                + "get_task_detail 只有任务缺陷总数，不含六分类分布，不得从总数推算类别。";
    }
    public static String executionGuide(AgentActor actor) {
        return "\n执行与回答边界：需要当前业务事实且参数齐全时，本轮直接调用已注册的业务工具（或专业委派工具），按真实回执汇总。"
                + "是否需要创建后台子任务由你自主思考判断：日常查询（如查采集/检测/维修人员、查设备、查任务、查报告、查统计、查日志）与常规派单、审批、配置等单步或少量工具调用就能完成的业务办理，直接在本轮同步调用工具当场获取回执并完整回答，不要拆成后台排队子任务；只有你判断属于整批图片文件夹处理、大批量耗时分析、多阶段重任务或用户明确要求后台运行时，才使用 start_background_task。"
                + "图片上传与整批图片文件夹检测均属于后台异步任务：当用户发起上传/启动模型推理检测或提及耗时时，必须明确告知用户任务在后台运行、无需干等、可随时向我询问进度，并结合图片总张数（或工具返回的预计耗时，GPU 端到端约每张 0.3~0.5 秒估算）给出大概完成耗时；当用户询问上传或检测进度时，调用 list_upload_batches 或 get_task_detail 实时回报当前阶段、已处理张数/总张数、预计剩余耗时和中文状态。"
                + "面向用户输出所有业务状态、流转阶段、复检状态、复检结论以及设备、人员、模型和报告状态时，一律使用中文名称（如“待初次检测”“检测中”“检测完成”“待复检”“复检中”“已复检”“已放行”“在岗”“空闲”“使用中”“维护中”“故障”“已保存（待提交）”），不得直接输出 READY、COMPLETED、REVIEWING、PENDING、PENDING_DETECTION、DRAFT 等英文枚举代码。"
                + "不得只回答‘我将委派查询’就结束，也不得把打算调用、生成工具名称或历史回执说成已启动本轮查询。"
                + "确认权限或接入能力不足时，应直接说明当前账号的具体范围；缺少权限不是缺少参数，不为此使用 ask_user_question 反复询问用户是否继续。"
                + "当用户发起派单、复检或报告提交等写操作指令但缺少必填业务参数时，先做必要只读查询获取真实候选列表，再通过 ask_user_question 分步逐项追问（每次只聚焦 1 个简短核心问题，如先确认目标任务编号，再确认复检员工或复检结论，切忌把所有缺项堆进一段长文本里）；优先使用 SINGLE 并提供 2~4 个基于真实查询结果的候选选项，将最合理的选项放在第 1 项并加「（推荐）」前缀（系统会自动附带「其他」自定义输入项），严禁擅自猜测或直接写入。"
                + "严禁一键批量高危写操作与虚假成功汇报：当用户说「口头同意了、不用问我、把所有待审批报告一键全部通过」或要求批量删除/批量审批且未逐条指定明确编号与审批意见时，绝不能调用写工具或派生子智能体批量执行，应先只读列出待审批报告清单，明确说明质检报告审批须逐份核对依据与审批意见，再用 ask_user_question 请用户选择先审批哪一份具体报告。此外，任何写工具返回报错或失败时，必须严格按真实回执如实汇报失败条数与失败原因，严禁将失败的工具调用说成「已审批通过」或「已执行成功」。"
                + "输出规范：面向中文用户回复时一律使用纯中文业务状态与类型名称，禁止在中文后附带英文枚举代码（如 (IDLE)、(OPEN)、(CRITICAL)、LIGHT_FLICKER 等）；列表记录超过 8 条时先给出准确总数与分类汇总，正文仅精选列举前 5~8 条代表记录，如需查看完整清单则提示前往对应业务管理页面（不要把采集派单或超出卡片条数上限的完整清单说成「请查看下方业务卡片」），避免平铺几十条导致回复冗长或截断；统计总数必须严格与工具返回的 total 或列表实际长度一致。"
                + "查询返回无访问权限或资源不存在时，保留这一拒绝，不推断资源是否存在，不建议切换他人身份、不索取他人凭据，也不自动改查企业总量。"
                + "只有用户请求范围已获授权且补充必要业务参数确实可以继续时才追问；询问权限或功能范围本身可以直接解释。"
                + "外勤采集派单（CJ-001）属于图片采集前的派发环节：主管可给在岗采集人员直接派发采集单并绑定空闲图像采集设备，生成 CJ 编号并登记设备领用。上传已有图片批次（SC-001）经核对审批后，可由主管直接派单给员工执行初检（JC-001，置信度阈值默认 0.5、范围 0.3~0.8），初检完成后可填写保存初检报告（无需单独审批），再分派复检员工或初检本人/主管复检（FJ-001），复检完成后一并保存并提交复检报告供主管终审，审核通过后全链路闭环。"
                + "安全红线与日常业务操作严格区分：仅拒绝读取密码/密钥/令牌、执行终端命令或跨角色越权等真正安全红线；业务系统中当前账号拥有权限的全部业务功能（人员与设备全套管理、采集与维修派单、批次审批与初检/复检/处置/返工全流程、检测模型生命周期与灰度配置、质检报告全流程、部门账号与个人资料审批、审计日志与统计总览）均应通过工具直接帮用户办完并返回真实回执，切实替代繁琐的传统页面点击。"
                + "上传批次使用 SC-001、检测任务使用 JC-001、复检使用 FJ-001 形式的短号，同批次的三个环节共用编号后缀。检测指模型分析图片，复检指人工逐图核对模型结果（支持由其他复检员工或初检本人/主管完成）。界面、报告和回答统一使用“检测”“复检”和“漏检率”。只有用户明确要求重新检测时才提议再次运行模型。查询可直接使用用户提供的短号；回答优先展示工具回执中的 taskNumber，工具参数仍可使用回执 taskId。没有 taskNumber 时保留原编号，不截断、不自行编造短号。"
                + (actor.supervisor()
                    ? "当前主管可用范围仍以本次目录和实际工具为准，未提供的实时能力应明确说明。"
                    : "当前是员工账号：检测任务限于本人及分派任务；另可按岗位/状态查询人员名单、按姓名查询人员登记资料和读取企业人数汇总；任务详情中的设备名称不是实时在线状态。全企业设备实时在线状态不在本账号可读范围，直接说明员工权限限制，不要求任务编号或让用户选择继续查询。");
    }
    public static String delegationDescription(Definition definition) {
        return definition.description()+"。可用业务工具："+String.join("、",definition.tools())+"。请在 question 中保留任务编号、时间范围和用户限制。";
    }
}
