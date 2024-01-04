
<!DOCTYPE html>
<%@page contentType="text/html" pageEncoding="windows-1251"%>
<html>
    <head>
   <jsp:useBean id="loginuser" class="Login.User" scope="application"/>
   <% if(loginuser.getAccessLevel()>1 || loginuser.getName()==null){%>
    <META http-equiv="refresh" content="0; URL=login.jsp">
   <%} %>
        <title>Управление измерительными спецификациями</title>
        <meta http-equiv="Content-Type" content="text/html; charset=windows-1251">
    </head>
    <body>
         <h2>  <a href="admin.jsp">Назад</a> </h2> 
         
        <div align="center">
        <applet code="javaspecification.SpcMainForm" archive="JavaSpecification.jar" width=800 height=600/>
        <PARAM name="AccessLevel" value=<%=loginuser.getAccessLevel()%> >
        <PARAM name="UserID" value=<%=loginuser.getUserID()%> >
        </applet>>
        
        </div>
        
    </body>
</html>