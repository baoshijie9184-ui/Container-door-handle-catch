"""Canonical personnel references in mutable business fields, using the historical directory migrations."""
import json
import re
from collections import defaultdict

ROLES = {'SUPERVISOR': 'SUP', 'DETECTION': 'DET', 'COLLECTION': 'COL', 'MAINTENANCE': 'MNT'}
PERSON = {'employeeNumber', 'employeeNumberAtOperation', 'employee', 'collector', 'reviewer', 'assignee',
          'approvedBy', 'submittedBy', 'createdBy', 'ownerUsername', 'deciderUsername', 'username',
          'updatedByUsername', 'dispatchedByUsername', 'assignedByName', 'dispositionOperator', 'reworkOperator'}
NOTES = {'notes', 'remarks', 'reviewRemark', 'dispositionRemark', 'decisionReason', 'reason', 'completionNote'}


def historical_numbers(employees, migration014):
    candidates = defaultdict(set)
    current = {int(e['id']): e['employee_number'] for e in employees}
    for row in employees:
        number = row['employee_number']
        prefix = ROLES[row['employee_type']]
        if not re.fullmatch(prefix + '-(?!000)[0-9]{3}', number):
            raise ValueError('Directory has a noncanonical personnel identity')
        suffix = number[-3:]
        candidates[prefix + '-0' + suffix].add(number)
        if prefix != 'SUP':
            for alias in ('EMP-' + suffix, 'EMP-0' + suffix):
                candidates[alias].add(number)
    for ident, role, old, intermediate in re.findall(
            r"\((\d+),'([A-Z]+)','([A-Z0-9-]+)','([A-Z0-9-]+)'\)", migration014):
        new = ROLES[role] + intermediate[-4:]
        if current.get(int(ident)) != new:
            continue
        candidates[old].add(new)
        if re.fullmatch('DET-2026[0-9]{2}', old):
            candidates['EMP-' + old[4:]].add(new)
    return {k: next(iter(v)) for k, v in candidates.items() if len(v) == 1}


class PersonnelNumbers:
    def __init__(self, aliases):
        self.aliases = aliases
        words = '|'.join(re.escape(k) for k in sorted(aliases, key=len, reverse=True)) or '(?!)'
        self.pattern = re.compile(r'(?<![A-Za-z0-9_/-])(?:' + words + r')(?![A-Za-z0-9_/-])')

    def text(self, value):
        return self.pattern.sub(lambda m: self.aliases[m[0]], value) if isinstance(value, str) else value

    def fields(self, value):
        if isinstance(value, list):
            return [self.fields(v) for v in value]
        if not isinstance(value, dict):
            return value
        out = {}
        for field, item in value.items():
            if field in PERSON and isinstance(item, str):
                out[field] = self.aliases.get(item, item)
            elif field in NOTES and isinstance(item, str):
                out[field] = self.text(item)
            elif field == 'reviewAnnotationsJson' and isinstance(item, str) and item:
                old = json.loads(item)
                new = self.fields(old)
                out[field] = json.dumps(new, ensure_ascii=False, separators=(',', ':')) if new != old else item
            else:
                out[field] = self.fields(item)
        return out
