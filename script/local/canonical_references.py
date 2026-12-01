"""Resolve business references using the recorded batch, camera register and employee directory."""
import hashlib
import json
import re

CAMERA = re.compile(r'(?<![A-Za-z0-9])DEV-(?:[A-Za-z0-9]+-)*[0-9]+(?![A-Za-z0-9])')
def compact(value):
    return json.dumps(value,ensure_ascii=False,separators=(',',':'))

def sha(data):
    return hashlib.sha256(data if isinstance(data,bytes) else data.encode()).hexdigest()

class References:
    def __init__(self, directory, cameras, folders, tasks):
        self.directory=directory
        self.staff=re.compile(r'(?<![A-Za-z0-9])(?:'+'|'.join(re.escape(k) for k in sorted(directory,key=len,reverse=True))+r')(?![A-Za-z0-9])')
        self.cameras=cameras
        self.folders=folders
        self.tasks=tasks
        self.objects={}
        self.legacy_owners={}
        self.upload_owners={}

    def labels(self,text):
        if not isinstance(text,str):return text
        current=self.staff.sub(lambda m:self.directory[m[0]],text)
        return CAMERA.sub(lambda m:self.cameras.get(m[0],'原设备未关联'),current)

    def path(self,key):
        if key in self.objects:return self.objects[key]
        if key.startswith('detection/'):
            root='/'.join(key.split('/')[:6])
            owner=self.legacy_owners.get(root)
            if owner:
                previous,employee=owner
                return self.labels(key.replace(previous,employee))
        if key.startswith('CDHC/'):
            parts=key.split('/',5)
            if len(parts)==6:
                prefix='/'.join(parts[:5])+'/'
                return self.folders.get(prefix,prefix)+self.labels(parts[5])
        return self.labels(key)

    def document(self,value,task=None,field=''):
        if isinstance(value,dict):
            associated=self.tasks.get(value.get('taskId')) if isinstance(value.get('taskId'),str) else None
            return {k:self.document(v,associated or task,k) for k,v in value.items()}
        if isinstance(value,list):return [self.document(v,task,field) for v in value]
        if not isinstance(value,str):return value
        if field=='collector':
            name=re.sub(r'^原采集人未提供[;；]\s*上传账号\s*','',value)
            if name in self.directory and self.directory[name].startswith('历史账号-'):
                return '原采集人未提供'
        if field=='createdBy' and task:
            original,current=self.upload_owners.get(task['task_id'],(None,None))
            if value==original:return current
        if field in ('taskId','sessionId','dispatchId','workflowUuid','requestId','previousNumber'):
            return value
        if value.startswith(('CDHC/','detection/')):return self.path(value)
        if value.lstrip().startswith(('{','[')):
            try:decoded=json.loads(value)
            except ValueError:return self.labels(value)
            changed=self.document(decoded,task)
            return compact(changed) if changed!=decoded else value
        if task and field in ('batchNo','batchCode','imageFolderName','registeredFolderName'):
            return task['upload_number'] or self.labels(value)
        if field in ('deviceCode','deviceName') and CAMERA.fullmatch(value):return self.cameras.get(value)
        return self.labels(value)

    def report(self,text,task):
        if not text:return text
        for old,new in ((task['task_id'],task['detection_number'] or task['upload_number']),
                        (task['batch_no'],task['upload_number']),
                        (task['registered_folder_name'],task['upload_number'])):
            if old and new and len(old)>3:
                text=re.sub(r'(?<![A-Za-z0-9])'+re.escape(old)+r'(?![A-Za-z0-9])',lambda _:new,text)
        def source_number(match):
            parent=self.tasks.get(match[2])
            return match[1]+parent['upload_number'] if parent and parent['upload_number'] else match[0]
        text=re.sub(r'((?:原图批次|原上传批次|上传批次)\s+)([A-Za-z0-9_-]+)',source_number,text)
        return self.labels(text)
