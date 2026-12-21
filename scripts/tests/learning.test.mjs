import test from 'node:test';
import assert from 'node:assert/strict';
import {readFileSync} from 'node:fs';
import vm from 'node:vm';

const source = readFileSync(new URL('../../app/src/main/assets/learning.js',import.meta.url),'utf8');
function portal(site,host,els=[]) {
  const items = [];
  class XHR {
    addEventListener(_,fn) { this.load = fn; }
    send() { this.load(); }
  }
  const window = {
    sdutLearningSite:site,location:new URL('https://'+host+'/course'),
    document:{querySelector:()=>null,querySelectorAll:()=>els},
    XMLHttpRequest:XHR, URL, URLSearchParams, addEventListener(){}, fetch:async()=>({url:'about:blank'}),
    sdutLearning:{postMessage:m=>items.push(...JSON.parse(m).rows)}
  };
  window.window=window;
  vm.runInNewContext(source,window);
  return {items,scan:window.sdutReadTasks,receive(path,json){
    const xhr = new XHR();
    xhr.responseURL=new URL(path,window.location).href;
    xhr.responseText=JSON.stringify(json);
    xhr.send();
  }};
}

test('学习通作业、互评和未知状态分开处理，忽略其他来源',()=>{
  const p=portal('CX','mooc1.chaoxing.com');
  const response={status:true,data:[{title:'作业',stuStatus:3},{title:'评阅',stuStatus:0,evaluation:1},{title:'待核对'}]};
  p.receive('https://example.org/work/api/task',response);
  p.receive('/login',response);
  assert.equal(p.items.length,0);
  p.receive('/mooc-ans/work/api/task?courseId=12',response);
  assert.deepEqual(p.items.map(x=>x.state),['DONE','OPEN','UNKNOWN']);
  assert.equal(p.items[1].kind,'互评');
  assert.equal(p.items[0].courseId,'12');
});

test('网页考试列表提取标题和北京时间',()=>{
  const p=portal('CX','mooc1.chaoxing.com',[{
    innerText:'模拟考试 待提交 截止 2027-01-05 15:30',getAttribute:()=> '模拟考试;待提交',
    dataset:{courseId:3},querySelector:()=>null
  }]);
  p.scan();
  assert.equal(p.items[0].title,'模拟考试');
  assert.equal(p.items[0].kind,'考试');
  assert.equal(p.items[0].due,Date.UTC(2027,0,5,7,30));
});

test('智慧树共享课、AI 进度、嵌套待办及补交',()=>{
  const p=portal('ZHS','onlineweb.zhihuishu.com');
  p.receive('/queryShareCourseInfo',{result:{courseOpenDtos:[{courseName:'共享',progress:'32.5%'}]}});
  p.receive('/queryStudentAICourseList',{rt:[{courseName:'AI',schedule:76}]});
  p.receive('/findNoFinishTaskTotal',{code:200,data:{list:[{content:{id:7,courseId:15,taskName:'考试',taskType:2}}]}});
  p.receive('https://learn.polymas.com/task/taskList',{data:[
    {id:7,courseId:15,taskName:'考试',taskType:2,examStatus:11},
    {taskName:'补交',examStatus:8,endTime:1700000000000,latestSubmitTime:2000000000000},
    {taskName:'未知'}
  ]});
  assert.deepEqual(p.items.map(r=>r.state),['COURSE','COURSE','OPEN','DONE','OPEN','UNKNOWN']);
  assert.equal(p.items[0].progress,'32.5%');
  assert.equal(p.items[1].progress,'76%');
  assert.equal(p.items[2].id,p.items[3].id);
  assert.equal(p.items[4].due,2000000000000);
});

test('课程伴侣按课程编号补名称，日期缺省为当日 23:59',()=>{
  const p=portal('ETC','etcnew.sdut.edu.cn');
  p.receive('/mobile/hw/stu/findStuUnDoHwTaskList.do',{status:1,datas:{
    courseList:[{id:2,name:'课程'}],hwtList:[{courseId:2,title:'作业',deadline:'2027/1/2'}]
  }});
  p.receive('/mobile/stuUnDoTestTaskList.do',{status:1,datas:{testList:[{title:'练习',expiredTimeStr:'2027-02-30'}]}});
  assert.equal(p.items[0].course,'课程');
  assert.equal(p.items[0].due,Date.UTC(2027,0,2,15,59));
  assert.equal(p.items[1].kind,'测试');
  assert.equal(p.items[1].due,null);
});
