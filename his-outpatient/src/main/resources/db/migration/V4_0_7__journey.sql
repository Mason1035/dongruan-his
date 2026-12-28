-- Only update unchanged course defaults. Keep local edits, unpublishing and model permissions.

UPDATE rag_document SET body='收到候补名额通知后，打开首页或「消息」，核对就诊人和时段。请在本次倒计时结束前完成模拟付款，最晚到该时段开始。不同批次的保留时长可能不同。超时或取消后名额会顺延给下一人，不会自动扣款。付完后请确认已有就诊凭证。',revision=revision+1,updated_at=CURRENT_TIMESTAMP
 WHERE title='候补有号后的操作' AND published=1 AND allow_model=0 AND revision=2
 AND keywords='候补有号 候补成功 候补通知 候补到了 候补过期 候补超时 取消候补 保留多久 候补缴费 候补能等多久 候补付款' AND body='收到候补名额通知后，在首页或「消息」核对就诊人和时段，按页面倒计时及时模拟付款。名额最多保留 10 分钟，最晚到该时段开始。超时或取消会顺延给下一人，不会自动扣款。付款后请确认已有就诊凭证。';

UPDATE rag_document SET body='请先看首页本次就诊。仍在诊、医生需要的项目都已完成且显示「回诊报到」时，到达原诊区后按此按钮，核对姓名、就诊卡和诊室，确认报到后等回诊叫号。沿用本次就诊，无需重复挂号或付挂号费。只出了一部分时先核对剩下的项目。已结诊或找不到入口，请联系分诊台核实安排。',revision=revision+1,updated_at=CURRENT_TIMESTAMP
 WHERE title='结果齐了怎样回诊' AND published=1 AND allow_model=0 AND revision=1
 AND keywords='回诊 报告齐了 结果出来后 报告都出来 报告出来 检查完还要 检验完还要 看结果要挂 看结果要再挂 报告出来后 报告出来了 报告出齐 检查都做完 检查完了 检查完怎么办 检查之后怎么办 结果出来了 报告都出了 看完报告 回去找医生' AND body='先看首页本次就诊状态。仍在诊、需要的检查检验和处置都已完成，按清单提示带原就诊凭证回原诊室，医生可以查看结果，无需重复挂号。只出了一部分时先核对剩下项目。已经结诊或另一天复诊，请先向诊台确认安排。';

UPDATE rag_document SET body='打开「就诊档案」里的「处方」核对药品和进度。待审方、待调配、待复核都表示药房仍在处理。显示待发药或待取药后，带就诊凭证到一楼门诊药房核对领取。已发药、已退药或审方驳回的项目请勿重复领取。付款结果不清楚时先核对本次费用。',revision=revision+1,updated_at=CURRENT_TIMESTAMP
 WHERE title='药费已付去哪里领取' AND published=1 AND allow_model=0 AND revision=1
 AND keywords='待取药 处方待取 等发药 待发药 药费交了 药费已付 药费付了 交完药费 付完药费 药房领药 领药 取药带什么 拿药带什么 取药流程 取药凭证 怎么拿药 去哪拿药 怎么取药' AND body='处方显示已缴费、待取药时，带就诊凭证到一楼门诊药房，出示给药师核对。等药师审核并发药，再核对药品名称和数量。若仍待缴费，先核对原付款结果。已发药、已退药或审方驳回的项目请勿重复领取。';

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '找常看的医生','收藏医生 收藏了医生 取消收藏 常用医生 常看的医生 再找上次医生 看过的医生 找以前的医生 看过哪个医生 医生介绍','在首页展开「按科室找医生」。点「已收藏」找常用医生，点「看过的」找曾接诊的医生。点医生可查看排班。收藏跟随当前就诊卡，代办时先确认就诊人。收藏不占号，仍需选择实际出诊时段并付款。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='找常看的医生');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '分诊与测量记录','分诊台 护士分诊 分诊之后 量体温 分诊记录 护理记录 测量记录 生命体征','到院报到后请按原就诊凭证去候诊区。护士会核对就诊人、诊室并记录实际测量结果。在就诊详情可查看已保存的测量记录。分诊不改变已挂的医生，不需要再付挂号费。信息有误请联系分诊台。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='分诊与测量记录');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '检查时间预约和改约','预约检查时间 预约检查 怎么约检查 检查时间 检查改约 改约检查 检查预约 检查室排队 检查签到 检查叫号','检查费支付后，在首页就医清单找到本次检查，打开详情点「预约检查时间」。按日期选择可用设备和时段，核对后提交。未签到时如有「改约检查时间」可重新选择，成功后再按新预约前往。到检查区请让工作人员核对并签到，留意现场叫号。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='检查时间预约和改约');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '标本退回和重新采集','重新采集 重新采样 补采 标本退回 退回标本 检验重采 标本被退回 采样不合格 重新抽血','清单提示重新采集时，请核对原检验项目，到检验区让工作人员确认退回原因和重新采集安排。沿用这张检验单，无需自行再挂号或重复缴费。显示已采集或已签收时，请等结果发布。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='标本退回和重新采集');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '回诊号与普通候诊号','回诊号 回诊已叫号 继续接诊 回诊过号 回诊排队 回诊报到在哪里 过了回诊号 错过回诊号','回诊报到后，首页会显示本次回诊号。请在原诊区留意叫号，叫到后去显示的诊室。错过回诊叫号请联系分诊台核对重排，无需另挂同一次就诊。跨日请以首页显示的回诊号为准。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='回诊号与普通候诊号');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '并排查看历史检验值','对比报告 报告对比 历史检验 健康时间轴 对照结果 检验结果对照 检验对比 指标对比 历史化验 历史趋势','在「就诊档案」选择「健康时间轴」，确认当前就诊卡，再展开「检验结果对照」。可按日期或科室筛选。至少有两份报告同时满足项目、指标、单位相同且结果为已发布的数值，才能对照。点结果可打开原报告。具体含义请咨询接诊医生。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='并排查看历史检验值');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '药房处理进度','待审方 待调配 调配中 待复核 药房处理中 药房正在处理 为什么还不能取药 已调配 还没调配 药品复核','待审方、待调配、待复核都是药房正在处理的步骤，请勿重复付款或提前领药。显示待发药或待取药后，按就医清单提示带就诊凭证去药房核对。多张处方进度可能不同，请逐项查看。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='药房处理进度');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '驳回后的新旧处方','处方已重开 原方 已重开为处方 重新开药 重开处方 医生不重开 已处理不重开 不再开药','审方驳回的原单会退款，不能继续取药。点开本次就诊查看处理说明。已重开时请按关联的新处方号核对项目和费用，仅对待缴的新单付款。医生确认不重开时无需处理原单。如仍显示待核对，仍在诊时请联系原诊室。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='驳回后的新旧处方');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '查看随访和回复','随访计划 随访回复 怎么随访 提交随访反馈 医生回复 复诊提醒 随访日期','进入「消息」，核对当前就诊卡、科室、就诊日期和随访日期。打开相应计划，根据页面提示填写反馈，提交后可在这里看医生回复。随访反馈不会自动预约挂号。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='查看随访和回复');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '查看院内公告','院内公告 已读回执 已读公告 确认阅读 院内消息 公告在哪','打开「消息」选择「公告」，核对公告标题、时间和正文后，点「我已阅读」。代办时请核对就诊卡，切卡后公告回执分别记录。过期或已撤回的公告不再显示。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='查看院内公告');

INSERT INTO rag_document(title,keywords,body,published,allow_model,revision,updated_at)
 SELECT '用完门诊服务如何评价','评价医生 就诊评价 评价本次就诊 服务打分 满意度 反馈体验','在「就诊档案」的「全部」列表找到已结诊的记录，点「评价本次就诊」。先确认就诊人和日期，再选择服务环节与评分后提交。每次就诊只能提交一份评价。',1,0,1,CURRENT_TIMESTAMP
 WHERE NOT EXISTS (SELECT 1 FROM rag_document WHERE title='用完门诊服务如何评价');

INSERT INTO rag_revision(document_id, revision, title, keywords, body, published, allow_model, updated_at)
 SELECT id, revision, title, keywords, body, published, allow_model, updated_at FROM rag_document d
 WHERE NOT EXISTS (SELECT 1 FROM rag_revision h WHERE h.document_id=d.id AND h.revision=d.revision);
