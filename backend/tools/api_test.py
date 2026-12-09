# End-to-end API test. Run ONLY on a fresh throwaway database (schema + create_admin admin/Admin12345),
# with require_https=false and: php -S 127.0.0.1:8765 -t backend/api
import json,urllib.request,datetime
def call(route,body={},tok=None):
    h={'Content-Type':'application/json'}
    if tok:h['Authorization']='Bearer '+tok
    r=urllib.request.Request('http://127.0.0.1:8765/index.php?route='+route,json.dumps(body).encode(),h)
    try:
        with urllib.request.urlopen(r) as x:return x.status,json.load(x)
    except urllib.error.HTTPError as e:return e.code,json.load(e)
bad=[]
def t(name,want,route,body={},tok=None):
    c,j=call(route,body,tok)
    if c!=want:bad.append(name); print('FAIL',name,c,j['message'])
    else:print('ok',name)
    return j['data']
today=str(datetime.date.today())
A=t('admin login',200,'login',{'username':'admin@example.com','password':'Admin12345'})['token']
sen=dict(id_number='OSCA-1',first_name='Juan',last_name='Cruz',birth_date='1950-01-02',gender='Male',address='Purok 1',barangay='Poblacion',contact_number='09171234567',password='Senior123')
t('register',200,'register',sen)
t('duplicate',409,'register',sen)
t('underage',400,'register',{**sen,'id_number':'X','first_name':'Y','birth_date':'2000-01-01'})
S=t('senior login',200,'login',{'username':'OSCA-1','password':'Senior123'})['token']
t('senior blocked from admin',403,'admin/seniors',{},S)
t('no token',401,'admin/seniors')
t('program',200,'admin/program_save',dict(name='Pension',amount=1000,min_age=60,start_date=today,end_date=today,status='OPEN'),A)
t('apply unverified',400,'me/apply',{'id':1},S)
t('verify',200,'admin/senior_verify',{'id':1},A)
t('apply',200,'me/apply',{'id':1},S)
t('release before approval',409,'admin/release',dict(id=1,method='Cash',transaction_date=today),A)
t('approve needs remarks',400,'admin/application_approve',{'id':1},A)
t('under verification',200,'admin/application_verify',{'id':1},A)
t('approve',200,'admin/application_approve',{'id':1,'remarks':'ok'},A)
rel=dict(id=1,method='Cash',transaction_date=today)
t('release',200,'admin/release',rel,A)
t('double release',409,'admin/release',rel,A)
t('void',200,'admin/transaction_void',{'id':1,'remarks':'wrong'},A)
t('re-release',200,'admin/release',rel,A)
t('edit senior',200,'admin/senior_edit',{**sen,'id':1,'address':'Purok 2'},A)
t('establishment',200,'admin/establishment_save',dict(name='Botica',active='1'),A)
t('discount record',200,'admin/discount_record_add',dict(senior_id=1,discount_id=1,establishment_id=1,record_date=today,gross_amount=500,reference_no='R1'),A)
t('category',200,'admin/category_save',{'name':'Other'},A)
t('discount',200,'admin/discount_save',dict(category_id=1,title='T',percentage=5,active='1'),A)
t('announce',200,'admin/announce',{'title':'Hi','message':'Meeting'},A)
t('add admin',200,'admin/admin_add',dict(username='b',email='b@x.com',full_name='B',password='Admin12345'),A)
t('toggle admin',200,'admin/admin_toggle',{'id':3},A)
for r in 'dashboard seniors applications transactions programs categories discounts establishments discount_records notifications admins logs'.split():t(r,200,'admin/'+r,{},A)
for r in ['application_history','program_beneficiaries']:t(r,200,'admin/'+r,{'id':1},A)
for r in 'seniors programs categories discounts establishments barangays'.split():t('options '+r,200,'admin/options',{'type':r},A)
for r in 'registrations beneficiaries approved pending rejected distribution transactions discounts'.split():t('report '+r,200,'admin/report',{'type':r,'from':'2020-01-01','to':today},A)
for r in 'home profile applications programs history discounts discount_history notifications'.split():t('me/'+r,200,'me/'+r,{},S)
t('self edit',200,'me/update_profile',{'address':'New','contact_number':'09170000000','barangay':'HACK'},S)
assert t('barangay protected',200,'me/profile',{},S)['barangay']=='Poblacion'
t('change password',200,'password',{'current_password':'Senior123','new_password':'Senior456'},S)
t('forgot',200,'forgot',{'username':'nobody'})
t('bad reset',400,'reset',{'username':'admin','code':'000000','new_password':'Abcdef12'})
t('archive',200,'admin/senior_archive',{'id':1},A)
t('archived session',401,'me/home',{},S)
t('logout',200,'logout',{},A)
t('after logout',401,'admin/dashboard',{},A)
for i in range(5):call('login',{'username':'admin','password':'x'})
t('lockout',429,'login',{'username':'admin','password':'Admin12345'})
print('FAILURES:',bad)
