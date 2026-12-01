import json
import sys
from pathlib import Path

sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'script/local'))
from canonical_references import References

def test_numbers_keep_file_members_and_use_their_own_batch():
    task=dict(task_id='det_source_25',upload_number='SC-025',detection_number='JC-025',
              batch_no='old_batch',registered_folder_name='旧文件夹')
    old='CDHC/员工/历史账号-018/SC/SC-025/'
    new='CDHC/员工/DET-007/SC/SC-025/'
    refs=References({'DET-0001':'DET-001'},{'DEV-0001':'CAM-001'},{old:new},{task['task_id']:task})
    source={'taskId':task['task_id'],'nestedJson':json.dumps({'sourceKey':old+'images/abc.jpg',
            'imageFolderName':'旧文件夹','deviceName':'DEV-0001'}),'operator':'DET-0001'}
    result=refs.document(source)
    assert result['taskId']==task['task_id'] and result['operator']=='DET-001'
    assert json.loads(result['nestedJson'])=={'sourceKey':new+'images/abc.jpg','imageFolderName':'SC-025','deviceName':'CAM-001'}
    assert refs.document(result)==result
    assert refs.report('检测 det_source_25，批次 old_batch，设备 DEV-0001',task)=='检测 JC-025，批次 SC-025，设备 CAM-001'
    assert refs.document({'deviceCode':'DEV-0002'},task)['deviceCode'] is None
    assert refs.document({'sessionId':'session-DET-0001','operator':'DET-0001'})=={'sessionId':'session-DET-0001','operator':'DET-001'}
    group='detection/2026-11-01/东区/inspector.demo/CAM-001/批次'
    refs.legacy_owners[group]=('inspector.demo','DET-007')
    assert refs.path(group+'/Original/a.jpg')==group.replace('inspector.demo','DET-007')+'/Original/a.jpg'
    refs.directory['inspector.demo']='历史账号-018'
    refs.upload_owners[task['task_id']]=('inspector.demo','DET-007')
    assert refs.document({'collector':'原采集人未提供;上传账号 inspector.demo','createdBy':'inspector.demo'},task)=={
        'collector':'原采集人未提供','createdBy':'DET-007'}
    refs.tasks['det_source_24']={'upload_number':'SC-024'}
    assert refs.report('依据原图批次 det_source_24',task)=='依据原图批次 SC-024'
